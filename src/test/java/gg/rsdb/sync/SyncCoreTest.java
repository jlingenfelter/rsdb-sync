package gg.rsdb.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicLong;
import net.runelite.client.game.ItemStack;
import net.runelite.http.api.loottracker.LootRecordType;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class SyncCoreTest
{
	private static final String CODE = "abcdefghijklmnopqrstuvwxyz012345";

	@Test
	public void linkCodeNeedsAtLeast22UrlSafeCharacters()
	{
		assertNull(LinkCode.normalize(null));
		assertNull(LinkCode.normalize(""));
		assertNull(LinkCode.normalize("a".repeat(21)));
		assertNull(LinkCode.normalize("a".repeat(21) + "/"));
		assertNull(LinkCode.normalize("a".repeat(65)));
		assertEquals(CODE, LinkCode.normalize("  " + CODE + "\n"));
	}

	@Test
	public void backoffDoublesWithJitterUpToTenMinutes()
	{
		Backoff b = new Backoff(new Random(1));
		long first = b.fail();
		assertTrue(first >= 5_000 && first <= 6_000);
		long second = b.fail();
		assertTrue(second >= 10_000 && second <= 12_000);
		for (int i = 0; i < 30; i++)
		{
			assertTrue(b.fail() <= Backoff.MAX_MS * 12 / 10);
		}
		b.reset();
		assertTrue(b.fail() <= 6_000);
	}

	@Test
	public void responsesAreClassified()
	{
		assertEquals(Transport.Outcome.OK, OkHttpTransport.classify(200));
		assertEquals(Transport.Outcome.BAD_CODE, OkHttpTransport.classify(401));
		assertEquals(Transport.Outcome.REJECTED, OkHttpTransport.classify(400));
		assertEquals(Transport.Outcome.REJECTED, OkHttpTransport.classify(413));
		assertEquals(Transport.Outcome.RETRY, OkHttpTransport.classify(429));
		assertEquals(Transport.Outcome.RETRY, OkHttpTransport.classify(503));
		assertEquals(Transport.Outcome.RETRY, OkHttpTransport.classify(404));
		assertEquals(60_000, OkHttpTransport.retryAfterMs("60"));
		assertEquals(3_600_000, OkHttpTransport.retryAfterMs("99999"));
		assertEquals(-1, OkHttpTransport.retryAfterMs("soon"));
		assertEquals(-1, OkHttpTransport.retryAfterMs(null));
	}

	@Test
	public void lootFromOtherPlayersIsNeverSent()
	{
		assertNull(Loot.sourceType(LootRecordType.PLAYER));
		assertNull(Loot.drop("Some player", Loot.sourceType(LootRecordType.PLAYER), 100, List.of(new ItemStack(995, 10)), 1));
		assertEquals("event", Loot.sourceType(LootRecordType.EVENT));
		assertEquals("pickpocket", Loot.sourceType(LootRecordType.PICKPOCKET));
		assertEquals("npc", Loot.sourceType(LootRecordType.NPC));
	}

	@Test
	public void dropsAddUpStacksAndCleanNames()
	{
		SyncPayload.Drop d = Loot.drop("<col=ff0000>Vorkath</col>", "npc", 732,
			Arrays.asList(new ItemStack(995, 100), new ItemStack(995, 50), new ItemStack(536, 2), new ItemStack(-1, 1), new ItemStack(4151, 0)), 42);
		assertNotNull(d);
		assertEquals("Vorkath", d.source);
		assertEquals(Integer.valueOf(732), d.combatLevel);
		assertEquals(Arrays.asList(new SyncPayload.Item(995, 150), new SyncPayload.Item(536, 2)), d.items);
		assertTrue(d.id.length() >= 8 && d.id.length() <= 40);
		assertNull(Loot.drop("Goblin", "npc", 2, List.of(), 1));
		assertEquals("Zezima", Loot.clean("Zezima ", 12));
		assertEquals("abc", Loot.clean("abcdef", 3));
	}

	private static SyncPayload.Drop drop(int i)
	{
		return new SyncPayload.Drop("drop-" + String.format("%05d", i), i, "Goblin", "npc", 2, List.of(new SyncPayload.Item(526, 1)));
	}

	private static SyncPayload.Patch patch(String key, long observedAt)
	{
		return new SyncPayload.Patch(key, "herb", "Falador", null, "Ranarr", "growing", 1, 5, observedAt, observedAt + 1000);
	}

	@Test
	public void batchCapsDropsAndSplitsRequests()
	{
		PendingBatch b = new PendingBatch();
		for (int i = 0; i < PendingBatch.MAX_DROPS + 50; i++)
		{
			b.addDrop(drop(i));
		}
		assertEquals(PendingBatch.MAX_DROPS, b.dropCount());
		SyncPayload p = b.take(1);
		assertEquals(PendingBatch.DROPS_PER_REQUEST, p.drops.size());
		assertEquals("drop-00050", p.drops.get(0).id); // the oldest 50 were dropped
		assertEquals(PendingBatch.MAX_DROPS - PendingBatch.DROPS_PER_REQUEST, b.dropCount());
	}

	@Test
	public void snapshotsKeepOnlyTheLatestAndOlderOnesNeverWin()
	{
		PendingBatch b = new PendingBatch();
		assertNull(b.take(1));
		b.setBank(new SyncPayload.Bank(1, List.of(new SyncPayload.Item(995, 1))));
		b.setBank(new SyncPayload.Bank(2, List.of(new SyncPayload.Item(995, 2))));
		b.addPatches(List.of(patch("farming.1.1", 10)));
		SyncPayload sent = b.take(5);
		assertEquals(2, sent.bank.at);
		assertTrue(b.isEmpty());

		// While the send failed, a newer bank and a newer observation of the patch arrived.
		b.setBank(new SyncPayload.Bank(3, List.of()));
		b.addPatches(List.of(patch("farming.1.1", 20)));
		b.restore(sent);
		SyncPayload retry = b.take(6);
		assertEquals(3, retry.bank.at);
		assertEquals(1, retry.farming.patches.size());
		assertEquals(20, retry.farming.patches.get(0).observedAt);
	}

	@Test
	public void restoredDropsGoBackInOrderAtTheFront()
	{
		PendingBatch b = new PendingBatch();
		b.addDrop(drop(1));
		b.addDrop(drop(2));
		SyncPayload sent = b.take(1);
		b.addDrop(drop(3));
		b.restore(sent);
		List<String> ids = new ArrayList<>();
		for (SyncPayload.Drop d : b.take(1).drops)
		{
			ids.add(d.id);
		}
		assertEquals(Arrays.asList("drop-00001", "drop-00002", "drop-00003"), ids);
	}

	@Test
	public void jsonLeavesOutNulls()
	{
		SyncPayload p = new SyncPayload();
		p.bank = new SyncPayload.Bank(5, List.of(new SyncPayload.Item(995, 7)));
		JsonObject o = new Gson().fromJson(new Gson().toJson(p), JsonObject.class);
		assertEquals(1, o.get("v").getAsInt());
		assertFalse(o.has("player"));
		assertFalse(o.has("drops"));
		assertEquals(995, o.getAsJsonObject("bank").getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsInt());
		assertEquals(7, o.getAsJsonObject("bank").getAsJsonArray("items").get(0).getAsJsonObject().get("qty").getAsInt());
	}

	/** A transport that answers with the next queued outcome straight away. */
	private static class FakeTransport implements Transport
	{
		final List<String> bodies = new ArrayList<>();
		final List<String> codes = new ArrayList<>();
		Outcome next = Outcome.OK;
		long retryAfter = -1;

		@Override
		public void post(String code, String json, Callback callback)
		{
			codes.add(code);
			bodies.add(json);
			callback.done(next, retryAfter);
		}
	}

	private ScheduledExecutorService executor;
	private final AtomicLong clock = new AtomicLong(1_000_000);
	private String currentCode = CODE;
	private final List<String> badCodes = new ArrayList<>();

	@Before
	public void setUp()
	{
		executor = Executors.newSingleThreadScheduledExecutor();
	}

	@After
	public void tearDown()
	{
		executor.shutdownNow();
	}

	private SyncClient client(PendingBatch batch, FakeTransport t)
	{
		SyncClient c = new SyncClient(batch, t, new Gson(), executor, new Backoff(new Random(1)), clock::get, () -> currentCode, badCodes::add);
		c.start();
		return c;
	}

	@Test
	public void sendsNothingWithoutACodeOrWithoutData()
	{
		PendingBatch batch = new PendingBatch();
		FakeTransport t = new FakeTransport();
		SyncClient c = client(batch, t);
		c.flush();
		assertTrue(t.bodies.isEmpty());
		currentCode = null;
		batch.setBank(new SyncPayload.Bank(1, List.of()));
		c.flush();
		assertTrue(t.bodies.isEmpty());
		currentCode = CODE;
		c.flush();
		assertEquals(1, t.bodies.size());
		assertEquals(CODE, t.codes.get(0));
	}

	@Test
	public void retriesAfterBackoffOrRetryAfter()
	{
		PendingBatch batch = new PendingBatch();
		FakeTransport t = new FakeTransport();
		SyncClient c = client(batch, t);
		batch.addDrop(drop(1));
		t.next = Transport.Outcome.RETRY;
		t.retryAfter = 60_000;
		c.flush();
		assertEquals(1, batch.dropCount()); // put back
		c.flush();
		assertEquals(1, t.bodies.size()); // waiting
		clock.addAndGet(59_000);
		c.flush();
		assertEquals(1, t.bodies.size());
		clock.addAndGet(2_000);
		t.next = Transport.Outcome.OK;
		c.flush();
		assertEquals(2, t.bodies.size());
		assertTrue(batch.isEmpty());
		// The same drop id is sent again, so the server stores it once.
		assertEquals(t.bodies.get(0), t.bodies.get(1));
	}

	@Test
	public void aRejectedCodeStopsSendingUntilItChanges()
	{
		PendingBatch batch = new PendingBatch();
		FakeTransport t = new FakeTransport();
		SyncClient c = client(batch, t);
		batch.addDrop(drop(1));
		t.next = Transport.Outcome.BAD_CODE;
		c.flush();
		assertEquals(List.of(CODE), badCodes);
		assertTrue(c.isCodeRejected());
		assertTrue(batch.isEmpty());
		batch.addDrop(drop(2));
		c.flush();
		assertEquals(1, t.bodies.size());

		currentCode = "ZYXWVUTSRQPONMLKJIHGFEDCBA98";
		c.codeChanged();
		t.next = Transport.Outcome.OK;
		c.flush();
		assertEquals(2, t.bodies.size());
		assertFalse(c.isCodeRejected());
	}

	@Test
	public void nothingIsSentAfterStop()
	{
		PendingBatch batch = new PendingBatch();
		FakeTransport t = new FakeTransport();
		SyncClient c = client(batch, t);
		c.stop();
		batch.addDrop(drop(1));
		c.flush();
		assertTrue(t.bodies.isEmpty());
	}

	@Test
	public void aRefusedBatchIsDroppedNotRetried()
	{
		PendingBatch batch = new PendingBatch();
		FakeTransport t = new FakeTransport();
		SyncClient c = client(batch, t);
		batch.addDrop(drop(1));
		t.next = Transport.Outcome.REJECTED;
		c.flush();
		assertTrue(batch.isEmpty());
		c.flush();
		assertEquals(1, t.bodies.size());
	}
}
