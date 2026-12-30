import java.time.Duration;

import com.lavrox.ipwho.IpwhoClient;
import com.lavrox.ipwho.IpwhoInfo;
import com.lavrox.ipwho.JdkIpwhoTransport;

/** One-off check of the real API. Delete after one run. */
public class Live {

	public static void main(String[] args) {
		String key = System.getenv("IPWHO_API_KEY");
		if (key == null || key.isBlank()) {
			System.out.println("LIVE FAIL missing_key");
			System.exit(1);
		}
		boolean ok = false;
		try (IpwhoClient client = new IpwhoClient(key, Duration.ofSeconds(15), Duration.ofHours(1), 10,
				new JdkIpwhoTransport(), (error) -> {
				})) {
			IpwhoInfo info = client.lookup("91.0.0.1");
			if (info.error() == null && info.countryCode() != null && info.countryCode().length() == 2
					&& info.currency() != null && info.timezone() != null) {
				System.out.println("LIVE OK country=" + info.countryCode() + " currency=" + info.currency()
						+ " timezone=" + info.timezone());
				ok = true;
			}
			else {
				System.out.println("LIVE FAIL " + ((info.error() != null) ? info.error() : "missing_fields"));
			}
		}
		catch (Throwable ex) {
			System.out.println("LIVE FAIL " + ex.getClass().getSimpleName());
		}
		System.exit(ok ? 0 : 1);
	}

}
