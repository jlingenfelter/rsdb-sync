package gg.rsdb.sync.hunter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import gg.rsdb.sync.SyncPayload;
import org.junit.Test;

public class BirdHouseReaderTest
{
	@Test
	public void seededBirdHouseIsReadyFiftyMinutesAfterSeeding()
	{
		// varp 3: a normal bird house, seeded
		SyncPayload.Patch p = BirdHouseReader.toPatch(BirdHouseSpace.MEADOW_NORTH, 3, 1_000, 2_000);
		assertEquals("birdhouse.meadow_north", p.key);
		assertEquals("birdhouse", p.type);
		assertEquals("Mushroom Meadow (North)", p.location);
		assertEquals("Bird House", p.crop);
		assertEquals("growing", p.state);
		assertEquals(2_000_000, p.observedAt);
		assertEquals(Long.valueOf((1_000 + 50 * 60) * 1000L), p.readyAt);
	}

	@Test
	public void builtAndEmptySpacesHaveNoReadyTime()
	{
		SyncPayload.Patch built = BirdHouseReader.toPatch(BirdHouseSpace.VALLEY_SOUTH, 22, 1_000, 2_000);
		assertEquals("filling", built.state);
		assertEquals("Magic Bird House", built.crop);
		assertNull(built.readyAt);
		SyncPayload.Patch empty = BirdHouseReader.toPatch(BirdHouseSpace.VALLEY_SOUTH, 0, 1_000, 2_000);
		assertEquals("empty", empty.state);
		assertNull(empty.crop);
		assertNull(empty.readyAt);
	}
}
