package com.lavrox.ipwho;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads IP addresses without ever asking a name server, which
 * {@code InetAddress.getByName} does for text that is not an address.
 */
final class IpAddresses {

	private static final Pattern BRACKETED = Pattern.compile("\\[(.*)](:\\d+)?");

	private static final Pattern IPV4_WITH_PORT = Pattern.compile("([0-9.]+):\\d+");

	private static final Pattern IPV4_PART = Pattern.compile("0|[1-9][0-9]{0,2}");

	private static final Pattern IPV6_GROUP = Pattern.compile("[0-9a-fA-F]{1,4}");

	// Private, local and reserved ranges have no location, and asking about them
	// still uses a lookup, so these are not sent.
	private static final List<Range> NOT_PUBLIC = ranges("0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10",
			"127.0.0.0/8", "169.254.0.0/16", "172.16.0.0/12", "192.168.0.0/16", "192.0.0.0/24", "192.0.2.0/24",
			"198.18.0.0/15", "198.51.100.0/24", "203.0.113.0/24", "224.0.0.0/4", "240.0.0.0/4", "::/128",
			"::1/128", "64:ff9b::/96", "2001:db8::/32", "fc00::/7", "fe80::/10", "ff00::/8");

	private IpAddresses() {
	}

	/**
	 * A public address.
	 *
	 * @param text the address in plain form
	 * @param cacheKey IPv4 addresses one by one; IPv6 addresses by their /64, the block
	 * one connection usually gets
	 */
	record Address(String text, String cacheKey) {
	}

	/** Returns the public address in the value, or null. */
	static Address publicAddress(String value) {
		if (value == null || value.length() > 128) {
			return null;
		}
		String ip = value.trim();
		// Some load balancers add a port: 203.0.113.7:5555 or [2001:db8::1]:5555.
		Matcher bracketed = BRACKETED.matcher(ip);
		Matcher withPort = IPV4_WITH_PORT.matcher(ip);
		if (bracketed.matches()) {
			ip = bracketed.group(1);
		}
		else if (withPort.matches()) {
			ip = withPort.group(1);
		}
		int zone = ip.indexOf('%');
		if (zone >= 0) {
			ip = ip.substring(0, zone);
		}
		byte[] bytes = parse(ip);
		if (bytes == null) {
			return null;
		}
		// An IPv4 address written as IPv6, in any spelling, is looked up as IPv4.
		if (bytes.length == 16 && isMappedIpv4(bytes)) {
			bytes = Arrays.copyOfRange(bytes, 12, 16);
			ip = (bytes[0] & 255) + "." + (bytes[1] & 255) + "." + (bytes[2] & 255) + "." + (bytes[3] & 255);
		}
		for (Range range : NOT_PUBLIC) {
			if (range.contains(bytes)) {
				return null;
			}
		}
		return new Address(ip, cacheKey(ip, bytes));
	}

	private static String cacheKey(String ip, byte[] bytes) {
		if (bytes.length == 4) {
			return ip;
		}
		StringBuilder key = new StringBuilder();
		for (int i = 0; i < 8; i++) {
			key.append(Character.forDigit((bytes[i] >> 4) & 15, 16)).append(Character.forDigit(bytes[i] & 15, 16));
		}
		return key.append("/64").toString();
	}

	private static boolean isMappedIpv4(byte[] bytes) {
		for (int i = 0; i < 10; i++) {
			if (bytes[i] != 0) {
				return false;
			}
		}
		return bytes[10] == (byte) 0xff && bytes[11] == (byte) 0xff;
	}

	/** Returns 4 or 16 bytes, or null when the text is not an address. */
	static byte[] parse(String ip) {
		return (ip.indexOf(':') < 0) ? parseIpv4(ip) : parseIpv6(ip);
	}

	private static byte[] parseIpv4(String ip) {
		String[] parts = ip.split("\\.", -1);
		if (parts.length != 4) {
			return null;
		}
		byte[] bytes = new byte[4];
		for (int i = 0; i < 4; i++) {
			if (!IPV4_PART.matcher(parts[i]).matches() || Integer.parseInt(parts[i]) > 255) {
				return null;
			}
			bytes[i] = (byte) Integer.parseInt(parts[i]);
		}
		return bytes;
	}

	private static byte[] parseIpv6(String ip) {
		int gap = ip.indexOf("::");
		if (gap >= 0 && ip.indexOf("::", gap + 1) >= 0) {
			return null;
		}
		List<Integer> head = groups((gap < 0) ? ip : ip.substring(0, gap), gap < 0);
		List<Integer> tail = (gap < 0) ? List.of() : groups(ip.substring(gap + 2), true);
		if (head == null || tail == null) {
			return null;
		}
		int count = head.size() + tail.size();
		if ((gap < 0) ? count != 8 : count > 7) {
			return null;
		}
		byte[] bytes = new byte[16];
		for (int i = 0; i < head.size(); i++) {
			put(bytes, i, head.get(i));
		}
		for (int i = 0; i < tail.size(); i++) {
			put(bytes, 8 - tail.size() + i, tail.get(i));
		}
		return bytes;
	}

	private static void put(byte[] bytes, int group, int value) {
		bytes[group * 2] = (byte) (value >> 8);
		bytes[group * 2 + 1] = (byte) value;
	}

	private static List<Integer> groups(String part, boolean atEnd) {
		List<Integer> groups = new ArrayList<>();
		if (part.isEmpty()) {
			return groups;
		}
		String[] tokens = part.split(":", -1);
		for (int i = 0; i < tokens.length; i++) {
			if (atEnd && i == tokens.length - 1 && tokens[i].indexOf('.') >= 0) {
				byte[] v4 = parseIpv4(tokens[i]);
				if (v4 == null) {
					return null;
				}
				groups.add(((v4[0] & 255) << 8) | (v4[1] & 255));
				groups.add(((v4[2] & 255) << 8) | (v4[3] & 255));
			}
			else if (IPV6_GROUP.matcher(tokens[i]).matches()) {
				groups.add(Integer.parseInt(tokens[i], 16));
			}
			else {
				return null;
			}
		}
		return groups;
	}

	private static List<Range> ranges(String... prefixes) {
		List<Range> ranges = new ArrayList<>();
		for (String prefix : prefixes) {
			int slash = prefix.indexOf('/');
			ranges.add(new Range(parse(prefix.substring(0, slash)), Integer.parseInt(prefix.substring(slash + 1))));
		}
		return List.copyOf(ranges);
	}

	private record Range(byte[] network, int bits) {

		boolean contains(byte[] address) {
			if (address.length != this.network.length) {
				return false;
			}
			for (int i = 0; i < this.bits; i++) {
				int mask = 0x80 >> (i % 8);
				if ((address[i / 8] & mask) != (this.network[i / 8] & mask)) {
					return false;
				}
			}
			return true;
		}

	}

}
