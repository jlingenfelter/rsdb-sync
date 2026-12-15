package gg.rsdb.sync;

import java.io.IOException;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** POSTs to https://rsdb.gg/api/v1/sync on OkHttp's own threads. */
@Slf4j
class OkHttpTransport implements Transport
{
	static final HttpUrl ENDPOINT = HttpUrl.get("https://rsdb.gg/api/v1/sync");
	private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

	private final OkHttpClient http;

	OkHttpTransport(OkHttpClient http)
	{
		this.http = http;
	}

	@Override
	public void post(String code, String json, Transport.Callback callback)
	{
		Request request = new Request.Builder()
			.url(ENDPOINT)
			.header("Authorization", "Bearer " + code)
			.post(RequestBody.create(JSON, json))
			.build();
		http.newCall(request).enqueue(new okhttp3.Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("RSDB sync request failed", e);
				callback.done(Outcome.RETRY, -1);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				try (response)
				{
					callback.done(classify(response.code()), retryAfterMs(response.header("Retry-After")));
				}
			}
		});
	}

	static Outcome classify(int status)
	{
		if (status >= 200 && status < 300)
		{
			return Outcome.OK;
		}
		if (status == 401 || status == 403)
		{
			return Outcome.BAD_CODE;
		}
		if (status == 400 || status == 413 || status == 422)
		{
			return Outcome.REJECTED;
		}
		// 404 means sync is switched off on the server; 408, 429 and 5xx are temporary.
		return Outcome.RETRY;
	}

	static long retryAfterMs(String header)
	{
		if (header == null)
		{
			return -1;
		}
		try
		{
			long seconds = Long.parseLong(header.trim());
			return seconds >= 0 ? Math.min(seconds, 3600) * 1000 : -1;
		}
		catch (NumberFormatException e)
		{
			return -1;
		}
	}
}
