package gg.rsdb.sync;

import java.util.Random;

/** Exponential backoff with jitter: 5 s, 10 s, 20 s ... up to 10 minutes. */
final class Backoff
{
	static final long BASE_MS = 5_000;
	static final long MAX_MS = 10 * 60_000;

	private final Random random;
	private int failures;

	Backoff(Random random)
	{
		this.random = random;
	}

	/** Records a failure and returns how long to wait before the next try. */
	long fail()
	{
		long delay = Math.min(MAX_MS, BASE_MS << Math.min(failures, 20));
		failures++;
		// up to 20% jitter so many clients do not retry in step
		return delay + (long) (random.nextDouble() * delay * 0.2);
	}

	void reset()
	{
		failures = 0;
	}

	int failures()
	{
		return failures;
	}
}
