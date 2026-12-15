package gg.rsdb.sync;

import com.google.gson.Gson;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/**
 * Sends the pending batch every few seconds, one request at a time, with backoff on
 * failure. Runs on the executor and OkHttp threads, never the client thread.
 */
@Slf4j
class SyncClient
{
	static final long FLUSH_INTERVAL_MS = 10_000;

	private final PendingBatch batch;
	private final Transport transport;
	private final Gson gson;
	private final ScheduledExecutorService executor;
	private final Backoff backoff;
	private final LongSupplier clock;
	private final Supplier<String> code;
	private final Consumer<String> onBadCode;

	private ScheduledFuture<?> timer;
	private boolean inFlight;
	private long notBefore;
	private String rejectedCode;

	SyncClient(PendingBatch batch, Transport transport, Gson gson, ScheduledExecutorService executor, Backoff backoff,
		LongSupplier clock, Supplier<String> code, Consumer<String> onBadCode)
	{
		this.batch = batch;
		this.transport = transport;
		this.gson = gson;
		this.executor = executor;
		this.backoff = backoff;
		this.clock = clock;
		this.code = code;
		this.onBadCode = onBadCode;
	}

	synchronized void start()
	{
		if (timer == null)
		{
			timer = executor.scheduleWithFixedDelay(this::flush, FLUSH_INTERVAL_MS, FLUSH_INTERVAL_MS, TimeUnit.MILLISECONDS);
		}
	}

	synchronized void stop()
	{
		if (timer != null)
		{
			timer.cancel(false);
			timer = null;
		}
	}

	/** The link code changed: forget an earlier rejection and send again straight away. */
	synchronized void codeChanged()
	{
		rejectedCode = null;
		notBefore = 0;
		backoff.reset();
	}

	/** True while the current code has been refused by the server. */
	synchronized boolean isCodeRejected()
	{
		String c = code.get();
		return c != null && c.equals(rejectedCode);
	}

	synchronized void flush()
	{
		try
		{
			// Stopped (plugin turned off): a retry scheduled earlier must not send anything.
			if (timer == null || inFlight || clock.getAsLong() < notBefore)
			{
				return;
			}
			String c = code.get();
			if (c == null || c.equals(rejectedCode))
			{
				return;
			}
			SyncPayload payload = batch.take(clock.getAsLong());
			if (payload == null)
			{
				return;
			}
			inFlight = true;
			transport.post(c, gson.toJson(payload), (outcome, retryAfterMs) -> done(c, payload, outcome, retryAfterMs));
		}
		catch (RuntimeException e)
		{
			// A scheduled task that throws is never run again; keep the timer alive.
			inFlight = false;
			log.warn("RSDB sync flush failed", e);
		}
	}

	private synchronized void done(String sentCode, SyncPayload payload, Transport.Outcome outcome, long retryAfterMs)
	{
		inFlight = false;
		switch (outcome)
		{
			case OK:
				backoff.reset();
				if (!batch.isEmpty() && timer != null)
				{
					executor.schedule(this::flush, 1, TimeUnit.SECONDS);
				}
				break;
			case RETRY:
				if (timer == null)
				{
					break;
				}
				batch.restore(payload);
				notBefore = clock.getAsLong() + Math.max(retryAfterMs, backoff.fail());
				log.debug("RSDB sync will retry after {} failures", backoff.failures());
				break;
			case BAD_CODE:
				if (sentCode.equals(code.get()))
				{
					rejectedCode = sentCode;
					batch.clear();
					onBadCode.accept(sentCode);
				}
				break;
			case REJECTED:
				log.warn("rsdb.gg refused a sync batch; it was discarded");
				backoff.reset();
				break;
		}
	}
}
