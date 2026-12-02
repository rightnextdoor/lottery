package com.lotteryapp.lottery.ingestion.source;

import java.security.KeyStore;
import java.security.cert.Certificate;
import java.util.Enumeration;
import java.util.Locale;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

final class SourceTlsSupport {
    private SourceTlsSupport() {}

    static SSLContext context(boolean useWindowsRoots) {
        try {
            if (!useWindowsRoots || !System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
                    || System.getProperty("javax.net.ssl.trustStore") != null) return SSLContext.getDefault();

            TrustManagerFactory defaults = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            defaults.init((KeyStore) null);
            KeyStore combined = KeyStore.getInstance(KeyStore.getDefaultType());
            combined.load(null, null);
            int index = 0;
            for (TrustManager manager : defaults.getTrustManagers()) {
                if (manager instanceof X509TrustManager x509) {
                    for (Certificate certificate : x509.getAcceptedIssuers())
                        combined.setCertificateEntry("java-" + index++, certificate);
                }
            }
            KeyStore windows = KeyStore.getInstance("Windows-ROOT");
            windows.load(null, null);
            Enumeration<String> aliases = windows.aliases();
            while (aliases.hasMoreElements()) {
                Certificate certificate = windows.getCertificate(aliases.nextElement());
                if (certificate != null) combined.setCertificateEntry("windows-" + index++, certificate);
            }
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(combined);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, trust.getTrustManagers(), null);
            return context;
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot initialize source HTTPS trust. Check Java/Windows trusted certificates "
                    + "or set lottery.ingestion.useWindowsRootTrust=false to use Java trust only.", exception);
        }
    }
}
