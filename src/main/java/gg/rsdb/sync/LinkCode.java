package gg.rsdb.sync;

import java.util.regex.Pattern;

/** Link codes are made by the RSDB app: 22 to 64 characters of A-Z a-z 0-9 _ - (at least 128 random bits). */
final class LinkCode
{
	private static final Pattern FORMAT = Pattern.compile("^[A-Za-z0-9_-]{22,64}$");

	private LinkCode()
	{
	}

	/** The trimmed code, or null when it is empty or not a valid code. */
	static String normalize(String raw)
	{
		if (raw == null)
		{
			return null;
		}
		String code = raw.trim();
		return FORMAT.matcher(code).matches() ? code : null;
	}
}
