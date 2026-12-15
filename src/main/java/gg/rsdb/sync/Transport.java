package gg.rsdb.sync;

/** Sends one JSON body. Implementations must not block the calling thread. */
interface Transport
{
	enum Outcome
	{
		/** Stored. */
		OK,
		/** Network error, rate limit or server error: try again later. */
		RETRY,
		/** The link code is unknown, revoked or expired: stop until it changes. */
		BAD_CODE,
		/** The server refused this body (validation or size): retrying it cannot help. */
		REJECTED,
	}

	interface Callback
	{
		/** @param retryAfterMs the server's Retry-After, or -1 */
		void done(Outcome outcome, long retryAfterMs);
	}

	void post(String code, String json, Callback callback);
}
