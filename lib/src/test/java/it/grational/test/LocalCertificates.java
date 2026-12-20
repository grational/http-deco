package it.grational.test;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.cert.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.*;

/** A short-lived test issuer, server key and local certificate revocation list. */
public final class LocalCertificates {
	private static final String PASSWORD = "test-only";
	private static final String LOOPBACK = "SAN=IP:127.0.0.1";
	private final File directory;
	private final KeyStore keys = KeyStore.getInstance("JKS");
	private final CertificateFactory certificates = CertificateFactory.getInstance("X.509");
	private final X509Certificate issuer;
	private final X509Certificate valid;

	public LocalCertificates(File directory) throws Exception {
		this.directory = directory;
		keytool("-genkeypair", "-alias", "issuer", "-keyalg", "RSA", "-keysize", "2048",
			"-dname", "CN=Local Test Issuer", "-startdate", "-20d", "-validity", "40",
			"-ext", "BC=ca:true", "-ext", "KU=keyCertSign,cRLSign");
		keytool("-genkeypair", "-alias", "server", "-keyalg", "RSA", "-keysize", "2048",
			"-dname", "CN=localhost", "-ext", LOOPBACK);
		keytool("-certreq", "-alias", "server", "-file", "server.csr");
		try (InputStream input = read("keys.jks")) {
			keys.load(input, PASSWORD.toCharArray());
		}
		issuer = (X509Certificate) keys.getCertificate("issuer");
		valid = issue(LOOPBACK, "-1d", "10");
		keytool("-gencrl", "-alias", "issuer", "-id", valid.getSerialNumber() + ":1", "-file", "issuer.crl");
	}

	private InputStream read(String name) throws Exception {
		return Files.newInputStream(new File(directory, name).toPath());
	}

	private void keytool(String... options) throws Exception {
		List<String> args = new ArrayList<>();
		args.add(new File(System.getProperty("java.home"), "bin/keytool").getPath());
		args.addAll(Arrays.asList(options));
		args.addAll(Arrays.asList("-storetype", "JKS", "-keystore", "keys.jks",
			"-storepass", PASSWORD, "-keypass", PASSWORD));
		File log = new File(directory, "keytool.log");
		Process process = new ProcessBuilder(args).directory(directory).redirectErrorStream(true)
			.redirectOutput(log).start();
		try {
			if (!process.waitFor(20, TimeUnit.SECONDS) || process.exitValue() != 0)
				throw new IllegalStateException(new String(Files.readAllBytes(log.toPath()), "UTF-8"));
		} finally {
			process.destroyForcibly();
		}
	}

	private X509Certificate issue(String host, String start, String days) throws Exception {
		keytool("-gencert", "-alias", "issuer", "-infile", "server.csr", "-outfile", "server.crt",
			"-ext", host, "-startdate", start, "-validity", days);
		try (InputStream input = read("server.crt")) {
			return (X509Certificate) certificates.generateCertificate(input);
		}
	}

	public String serverStore(String scenario) throws Exception {
		X509Certificate leaf = valid;
		if (scenario.equals("expired")) leaf = issue(LOOPBACK, "-10d", "1");
		if (scenario.equals("future")) leaf = issue(LOOPBACK, "+2d", "5");
		if (scenario.equals("expired-wrong")) leaf = issue("SAN=DNS:wrong.invalid", "-10d", "1");
		if (scenario.equals("wrong.host")) leaf = issue("SAN=DNS:wrong.invalid", "-1d", "10");
		X509Certificate[] chain = scenario.equals("self-signed")
			? new X509Certificate[]{(X509Certificate) keys.getCertificate("server")}
			: new X509Certificate[]{leaf, issuer};
		KeyStore server = KeyStore.getInstance("JKS");
		server.load(null, null);
		server.setKeyEntry("server", keys.getKey("server", PASSWORD.toCharArray()), PASSWORD.toCharArray(), chain);
		File store = new File(directory, scenario + ".jks");
		try (OutputStream output = Files.newOutputStream(store.toPath())) {
			server.store(output, PASSWORD.toCharArray());
		}
		return store.getPath();
	}

	public SSLSocketFactory clientFactory(String scenario) throws Exception {
		return clientContext(scenario).getSocketFactory();
	}

	public SSLContext clientContext(String scenario) throws Exception {
		TrustManagerFactory factory = TrustManagerFactory.getInstance("PKIX");
		KeyStore anchors = KeyStore.getInstance("JKS");
		anchors.load(null, null);
		anchors.setCertificateEntry("issuer", issuer);
		if (scenario.equals("untrusted-root")) {
			factory.init((KeyStore) null);
		} else if (scenario.equals("revoked")) {
			PKIXBuilderParameters params = new PKIXBuilderParameters(anchors, new X509CertSelector());
			try (InputStream input = read("issuer.crl")) {
				CRL list = certificates.generateCRL(input);
				if (!list.isRevoked(valid)) throw new AssertionError("Missing revoked server certificate");
				params.addCertStore(CertStore.getInstance("Collection",
					new CollectionCertStoreParameters(Collections.singleton(list))));
			}
			PKIXRevocationChecker checker = (PKIXRevocationChecker)
				CertPathValidator.getInstance("PKIX").getRevocationChecker();
			checker.setOptions(EnumSet.of(PKIXRevocationChecker.Option.PREFER_CRLS,
				PKIXRevocationChecker.Option.NO_FALLBACK));
			params.addCertPathChecker(checker);
			factory.init(new CertPathTrustManagerParameters(params));
		} else {
			factory.init(anchors);
		}
		TrustManager[] trust = factory.getTrustManagers();
		if (scenario.equals("pinning-test")) {
			X509TrustManager delegate = (X509TrustManager) trust[0];
			trust[0] = new X509TrustManager() {
				public X509Certificate[] getAcceptedIssuers() { return delegate.getAcceptedIssuers(); }
				public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException {
					delegate.checkClientTrusted(chain, auth);
				}
				public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
					delegate.checkServerTrusted(chain, auth);
					// Deliberately pin a different key from the server's.
					if (!issuer.getPublicKey().equals(chain[0].getPublicKey()))
						throw new CertificateException("Server key mismatch");
				}
			};
		}
		SSLContext context = SSLContext.getInstance("TLS");
		context.init(null, trust, null);
		return context;
	}
}
