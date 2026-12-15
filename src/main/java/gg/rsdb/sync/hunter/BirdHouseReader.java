package gg.rsdb.sync.hunter;

import gg.rsdb.sync.ProfileStore;
import gg.rsdb.sync.SyncPayload;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;

/**
 * Bird houses on Fossil Island, read from their varps as RuneLite's Time Tracking plugin does.
 * A seeded bird house is ready 50 minutes after it was seeded; the time it was seeded is kept
 * in the RS profile config so it survives a restart. Runs on the client thread (reads only).
 */
public class BirdHouseReader
{
	static final long DURATION_SECONDS = Duration.ofMinutes(50).getSeconds();
	private static final Set<Integer> FOSSIL_ISLAND_REGIONS = Set.of(14650, 14651, 14652, 14906, 14907, 15162, 15163);

	private final Client client;
	private final ProfileStore store;
	private final Map<BirdHouseSpace, long[]> data = new EnumMap<>(BirdHouseSpace.class);
	private boolean loaded;

	public BirdHouseReader(Client client, ProfileStore store)
	{
		this.client = client;
		this.store = store;
	}

	public void reset()
	{
		data.clear();
		loaded = false;
	}

	/** Returns every known bird house when one changed, otherwise an empty list. */
	public List<SyncPayload.Patch> update(WorldPoint location, long unixNow)
	{
		if (!FOSSIL_ISLAND_REGIONS.contains(location.getRegionID()) || location.getPlane() != 0)
		{
			return List.of();
		}
		load();
		Map<BirdHouseSpace, long[]> changed = new EnumMap<>(BirdHouseSpace.class);
		int removals = 0;
		for (BirdHouseSpace space : BirdHouseSpace.values())
		{
			int varp = client.getVarpValue(space.getVarp());
			long[] old = data.get(space);
			int oldVarp = old == null ? -1 : (int) old[0];
			if (varp != oldVarp)
			{
				changed.put(space, new long[]{varp, unixNow});
			}
			if (varp <= 0 && oldVarp > 0)
			{
				removals++;
			}
		}
		// As in Time Tracking: varps may not have arrived yet right after entering the region.
		if (changed.isEmpty() || removals > 2)
		{
			return List.of();
		}
		for (Map.Entry<BirdHouseSpace, long[]> e : changed.entrySet())
		{
			data.put(e.getKey(), e.getValue());
			store.set(configKey(e.getKey()), e.getValue()[0] + ":" + e.getValue()[1]);
		}
		List<SyncPayload.Patch> out = new ArrayList<>();
		for (Map.Entry<BirdHouseSpace, long[]> e : data.entrySet())
		{
			out.add(toPatch(e.getKey(), (int) e.getValue()[0], e.getValue()[1], unixNow));
		}
		return out;
	}

	static SyncPayload.Patch toPatch(BirdHouseSpace space, int varp, long since, long unixNow)
	{
		BirdHouseState state = BirdHouseState.fromVarpValue(varp);
		BirdHouse house = BirdHouse.fromVarpValue(varp);
		String crop = house == null ? null : house.getName();
		String s;
		Long readyAt = null;
		switch (state)
		{
			case SEEDED:
				s = "growing";
				readyAt = 1000 * (since + DURATION_SECONDS);
				break;
			case BUILT:
				// Built but not yet filled with seeds.
				s = "filling";
				break;
			case EMPTY:
				s = "empty";
				break;
			default:
				s = "unknown";
				break;
		}
		return new SyncPayload.Patch("birdhouse." + space.name().toLowerCase(Locale.ROOT), "birdhouse", space.getName(), null, crop, s,
			null, null, 1000 * unixNow, readyAt);
	}

	private static String configKey(BirdHouseSpace space)
	{
		return "birdhouse." + space.name();
	}

	private void load()
	{
		if (loaded)
		{
			return;
		}
		loaded = true;
		for (BirdHouseSpace space : BirdHouseSpace.values())
		{
			String v = store.get(configKey(space));
			if (v == null)
			{
				continue;
			}
			String[] parts = v.split(":");
			try
			{
				data.put(space, new long[]{Integer.parseInt(parts[0]), Long.parseLong(parts[1])});
			}
			catch (RuntimeException e)
			{
				// ignore a malformed value
			}
		}
	}
}
