package net.runelite.client.plugins.runeprogress;

/** Raised when the local RuneProgress API answers with a non-2xx status or cannot be reached. */
final class ApiException extends Exception
{
	private final int status;
	private final String code;
	private final boolean networkError;

	ApiException(int status, String code, String message, boolean networkError)
	{
		super(message);
		this.status = status;
		this.code = code;
		this.networkError = networkError;
	}

	int getStatus()
	{
		return status;
	}

	String getCode()
	{
		return code;
	}

	boolean isNetworkError()
	{
		return networkError;
	}
}
