package gg.rsdb.sync.farming;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import gg.rsdb.sync.ProfileStore;
import gg.rsdb.sync.SyncPayload;
import java.util.HashMap;
import java.util.Map;
import net.runelite.api.gameval.VarbitID;
import org.junit.Test;

public class FarmingReaderTest
{
	private static final long NOW = 1_700_000_000L;

	private final Map<String, String> config = new HashMap<>();
	private final ProfileStore store = new ProfileStore()
	{
		@Override
		public String get(String key)
		{
			return config.get(key);
		}

		@Override
		public void set(String key, String value)
		{
			config.put(key, value);
		}
	};

	private final FarmingPatch herb = new FarmingPatch("", VarbitID.FARMING_TRANSMIT_A, PatchImplementation.HERB);
	private final FarmingRegion falador = new FarmingRegion("Falador", 12083, false, herb);
	private final FarmingReader reader = new FarmingReader(null, store);

	private SyncPayload.Patch at(int value)
	{
		return reader.toPatch(herb, PatchImplementation.HERB.forVarbitValue(value), NOW, false);
	}

	@Test
	public void growingHerbIsReadyAtTheLastGrowthTick()
	{
		// Value 4: guam, growing, stage 0 of 5, one stage every 20 minutes.
		SyncPayload.Patch p = at(4);
		assertEquals("farming.12083." + VarbitID.FARMING_TRANSMIT_A, p.key);
		assertEquals("herb", p.type);
		assertEquals("Falador", p.location);
		assertNull(p.name);
		assertEquals("Guam", p.crop);
		assertEquals("growing", p.state);
		assertEquals(Integer.valueOf(0), p.stage);
		assertEquals(Integer.valueOf(5), p.stages);
		assertEquals(NOW * 1000, p.observedAt);
		long tickStart = NOW - NOW % 1200;
		assertEquals(Long.valueOf((tickStart + 4 * 1200) * 1000), p.readyAt);
	}

	@Test
	public void harvestableHerbIsReadyNowAndWeedsAreEmpty()
	{
		SyncPayload.Patch ready = at(10);
		assertEquals("harvestable", ready.state);
		assertEquals(Long.valueOf(NOW * 1000), ready.readyAt);

		SyncPayload.Patch weeds = at(0);
		assertEquals("empty", weeds.state);
		assertNull(weeds.crop);
		assertNull(weeds.readyAt);
		assertNull(weeds.stage);
	}

	@Test
	public void learnedOffsetShiftsTheTickBoundary()
	{
		long noOffset = FarmingReader.tickTime(20, 1, NOW, null, null);
		assertEquals(NOW - NOW % 1200 + 1200, noOffset);
		// An offset learned from a long enough tick moves every boundary back by that many minutes.
		long withOffset = FarmingReader.tickTime(20, 1, NOW, 7, 160);
		assertEquals(7 * 60, (noOffset - withOffset + 1200) % 1200);
		// An offset learned from a shorter tick than the crop's is not trusted.
		assertEquals(noOffset, FarmingReader.tickTime(20, 1, NOW, 7, 10));
	}

	@Test
	public void growthTicksAreRecognised()
	{
		PatchState guam0 = PatchImplementation.HERB.forVarbitValue(4);
		PatchState guam1 = PatchImplementation.HERB.forVarbitValue(5);
		PatchState guam2 = PatchImplementation.HERB.forVarbitValue(6);
		PatchState weeds = PatchImplementation.HERB.forVarbitValue(0);
		assertTrue(FarmingReader.isObservedGrowthTick(guam0, guam1));
		assertFalse(FarmingReader.isObservedGrowthTick(guam0, guam2));
		assertFalse(FarmingReader.isObservedGrowthTick(weeds, guam0));
	}
}
