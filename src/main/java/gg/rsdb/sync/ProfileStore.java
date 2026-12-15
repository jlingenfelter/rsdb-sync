package gg.rsdb.sync;

/** Small per-account values the readers keep between sessions (RuneLite RS profile config). */
public interface ProfileStore
{
	String get(String key);

	void set(String key, String value);
}
