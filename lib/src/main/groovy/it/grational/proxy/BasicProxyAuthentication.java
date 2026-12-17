package it.grational.proxy;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Properties;

/** Opt in to Basic authentication on the first plain HTTP upload to this proxy. */
public interface BasicProxyAuthentication extends ProxyAuthentication {
	String basicAuthorization();

	static boolean allowed() {
		String key = "jdk.http.auth.proxying.disabledSchemes";
		String disabled = System.getProperty(key);
		if (disabled == null) {
			String dir = "1.8".equals(System.getProperty("java.specification.version")) ? "lib" : "conf";
			File config = new File(System.getProperty("java.home"), dir + "/net.properties");
			Properties defaults = new Properties();
			if (config.isFile()) {
				try (FileInputStream input = new FileInputStream(config)) {
					defaults.load(input);
				} catch (IOException failure) {
					return false;
				}
			}
			disabled = defaults.getProperty(key, "");
		}
		for (String scheme : disabled.split(","))
			if ("Basic".equalsIgnoreCase(scheme.trim()))
				return false;
		return true;
	}
}
