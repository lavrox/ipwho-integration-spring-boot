package com.lavrox.ipwho;

/**
 * A failed lookup. It never holds the API key or the exception from the HTTP client.
 *
 * @param code the value that {@link IpwhoInfo#error()} has
 * @param status the HTTP status, or 0 when there was none
 * @param message a line for a log
 */
public record IpwhoError(String code, int status, String message) {
}
