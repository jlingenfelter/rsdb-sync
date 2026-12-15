package gg.rsdb.sync.farming;

import gg.rsdb.sync.ProfileStore;
import gg.rsdb.sync.SyncPayload;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;

/**
 * Reads farming patch varbits in the regions around the player, the way RuneLite's Time
 * Tracking plugin does, and turns each patch into what was planted and when it is ready.
 * Runs on the client thread (reads only).
 */
public class FarmingReader
{
	static final String OFFSET = "farmTickOffset";
	static final String OFFSET_PRECISION = "farmTickOffsetPrecision";
	/** A patch seen with the same value is re-sent at most this often. */
	static final long REFRESH_SECONDS = 5 * 60;

	private final Client client;
	private final ProfileStore store;
	private final FarmingWorld world = new FarmingWorld();
	private final Map<String, long[]> seen = new HashMap<>();
	private Collection<FarmingRegion> lastRegions;

	public FarmingReader(Client client, ProfileStore store)
	{
		this.client = client;
		this.store = store;
	}

	/** Forget what was seen (new login or another account). */
	public void reset()
	{
		seen.clear();
		lastRegions = null;
	}

	/**
	 * Reads the patches near {@code location}. Returns the patches that changed or were not
	 * re-sent for a while. {@code ticksSinceModalClose} guards growth-tick timing as in Time Tracking.
	 */
	public List<SyncPayload.Patch> update(WorldPoint location, int ticksSinceModalClose, boolean leagues, long unixNow)
	{
		List<SyncPayload.Patch> out = new ArrayList<>();
		Collection<FarmingRegion> regions = world.getRegionsForLocation(location);
		boolean newRegion = !regions.equals(lastRegions);
		for (FarmingRegion region : regions)
		{
			for (FarmingPatch patch : region.getPatches())
			{
				int value = client.getVarbitValue(patch.getVarbit());
				PatchState state = patch.getImplementation().forVarbitValue(value);
				if (state == null)
				{
					continue;
				}
				String key = key(patch);
				long[] prev = seen.get(key);
				if (prev != null && prev[0] == value && unixNow - prev[1] < REFRESH_SECONDS)
				{
					continue;
				}
				if (prev != null && prev[0] != value && !newRegion && ticksSinceModalClose > 1)
				{
					learnOffset(patch.getImplementation().forVarbitValue((int) prev[0]), state, leagues, unixNow);
				}
				seen.put(key, new long[]{value, unixNow});
				out.add(toPatch(patch, state, unixNow, leagues));
			}
		}
		lastRegions = regions;
		return out;
	}

	static String key(FarmingPatch patch)
	{
		return "farming." + patch.getRegion().getRegionID() + "." + patch.getVarbit();
	}

	SyncPayload.Patch toPatch(FarmingPatch patch, PatchState state, long unixNow, boolean leagues)
	{
		Produce produce = state.getProduce();
		boolean weeds = produce == Produce.WEEDS;
		String crop = weeds ? null : produce.getName();
		String cropState = weeds ? "empty" : state.getCropState().name().toLowerCase(Locale.ROOT);
		Long readyAt = null;
		int tickRate = state.getTickRate();
		if (leagues)
		{
			tickRate = tickRate / 5;
		}
		if (!weeds && produce != Produce.SCARECROW)
		{
			if (tickRate > 0)
			{
				readyAt = 1000 * tickTime(tickRate, state.getStages() - 1 - state.getStage(), unixNow, offsetMinutes(), offsetPrecision());
			}
			else if (state.getCropState() == CropState.HARVESTABLE)
			{
				readyAt = 1000 * unixNow;
			}
		}
		String type = patch.getImplementation().getTab().name().toLowerCase(Locale.ROOT);
		return new SyncPayload.Patch(key(patch), type, patch.getRegion().getName(), emptyToNull(patch.getName()), crop, cropState,
			weeds ? null : state.getStage(), weeds ? null : state.getStages(), 1000 * unixNow, readyAt);
	}

	private static String emptyToNull(String s)
	{
		return s == null || s.isEmpty() ? null : s;
	}

	private Integer offsetMinutes()
	{
		return parse(store.get(OFFSET));
	}

	private Integer offsetPrecision()
	{
		return parse(store.get(OFFSET_PRECISION));
	}

	private static Integer parse(String s)
	{
		try
		{
			return s == null ? null : Integer.valueOf(s);
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	/**
	 * Farming ticks have a per-account offset. Seeing a patch grow by exactly one stage
	 * pins it down (FarmingTracker#isObservedGrowthTick in Time Tracking).
	 */
	private void learnOffset(PatchState previous, PatchState current, boolean leagues, long unixNow)
	{
		if (previous == null || !isObservedGrowthTick(previous, current))
		{
			return;
		}
		int rate = previous.getTickRate();
		if (leagues)
		{
			rate = rate / 5;
		}
		if (rate <= 0)
		{
			return;
		}
		int offset = (int) Math.abs(((unixNow / 60) % rate) - rate);
		Integer precision = offsetPrecision();
		if (precision == null || rate >= precision)
		{
			store.set(OFFSET_PRECISION, Integer.toString(rate));
			store.set(OFFSET, Integer.toString(offset));
		}
	}

	static boolean isObservedGrowthTick(PatchState previous, PatchState current)
	{
		Produce produce = previous.getProduce();
		if (produce == Produce.WEEDS || current.getProduce() == Produce.WEEDS || current.getProduce() != produce || previous.getTickRate() <= 0)
		{
			return false;
		}
		CropState before = previous.getCropState();
		CropState after = current.getCropState();
		if (before == CropState.GROWING)
		{
			if ((after == CropState.GROWING && current.getStage() - previous.getStage() == 1) || after == CropState.DISEASED)
			{
				return true;
			}
			if (after == CropState.HARVESTABLE && !produce.getPatchImplementation().isHealthCheckRequired())
			{
				return true;
			}
		}
		return before == CropState.DISEASED && after == CropState.DEAD;
	}

	/**
	 * The unix time (seconds) of the farming tick {@code ticks} ticks after the one in
	 * progress at {@code requestedTime}, for a crop growing every {@code tickRate} minutes
	 * (FarmingTracker#getTickTime in Time Tracking).
	 */
	static long tickTime(int tickRate, int ticks, long requestedTime, Integer offsetMins, Integer offsetPrecisionMins)
	{
		long offset = 0L;
		if (offsetPrecisionMins != null && offsetMins != null && (offsetPrecisionMins >= tickRate || offsetPrecisionMins >= 40))
		{
			offset = (offsetMins % tickRate) * 60L;
		}
		long now = requestedTime + offset;
		long currentTick = now - (now % (tickRate * 60L));
		return currentTick + ticks * tickRate * 60L - offset;
	}
}
