package example;

import com.lavrox.ipwho.AllowCountries;
import com.lavrox.ipwho.BlockCountries;
import com.lavrox.ipwho.IpwhoInfo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootApplication
@RestController
public class Application {

	public static void main(String[] args) {
		SpringApplication.run(Application.class, args);
	}

	@GetMapping("/")
	IpwhoInfo home(IpwhoInfo visitor) {
		return visitor;
	}

	/** Refused for the listed countries. */
	@BlockCountries("AQ")
	@GetMapping("/shop")
	String shop(IpwhoInfo visitor) {
		return "Shop open. Prices in " + ((visitor.currency() != null) ? visitor.currency() : "USD") + ".\n";
	}

	/** Only for Australia and New Zealand, and refused when the country is unknown. */
	@AllowCountries(value = { "AU", "NZ" }, blockUnknown = true)
	@GetMapping("/anz")
	String anz() {
		return "Kia ora, and g'day.\n";
	}

}
