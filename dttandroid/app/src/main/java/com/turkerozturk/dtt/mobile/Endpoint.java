package com.turkerozturk.dtt.mobile;

import java.net.URI;
import java.util.Locale;

final class Endpoint {
    static String normalize(String raw, boolean allowLocalHttp) {
        URI value;
        try { value = URI.create(raw.trim()); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("Adres okunamadı."); }
        String host = value.getHost();
        if (host == null || value.getRawUserInfo() != null || value.getRawQuery() != null ||
                value.getRawFragment() != null || value.getPort() == 0 || value.getPort() > 65535 ||
                !("".equals(value.getRawPath()) || "/".equals(value.getRawPath()))) {
            throw new IllegalArgumentException("Yalnızca sunucu adresi ve port gir. Örn. https://dtt.example.org");
        }
        String scheme = value.getScheme() == null ? "" : value.getScheme().toLowerCase(Locale.ROOT);
        if ("http".equals(scheme)) {
            if (!local(host)) {
                throw new IllegalArgumentException("HTTP için bilgisayarın özel ağ IPv4 adresini kullan. Diğer adresler için HTTPS gerekli.");
            }
            if (!allowLocalHttp) {
                throw new IllegalArgumentException("İstek gönderilmedi. Güvendiğin bir ağdaysan “Yerel ağda şifresiz HTTP bağlantısına izin ver” kutusunu işaretle veya HTTPS kullan.");
            }
        } else if (!"https".equals(scheme)) {
            throw new IllegalArgumentException("Adres http:// veya https:// ile başlamalı.");
        }
        return scheme + "://" + host.toLowerCase(Locale.ROOT) + (value.getPort() < 0 ? "" : ":" + value.getPort());
    }

    private static boolean local(String host) {
        String[] octets = host.split("\\.", -1);
        if (octets.length != 4) return false;
        for (String part : octets) {
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return false;
        }
        int first = Integer.parseInt(octets[0]), second = Integer.parseInt(octets[1]);
        return first == 10 || first == 127 || (first == 192 && second == 168)
                || (first == 172 && second >= 16 && second <= 31);
    }

    static boolean sameOrigin(String base, String address) {
        try {
            URI a = URI.create(base), b = URI.create(address);
            return b.getRawUserInfo() == null && a.getScheme().equalsIgnoreCase(b.getScheme())
                    && a.getHost().equalsIgnoreCase(b.getHost()) && port(a) == port(b);
        } catch (IllegalArgumentException invalid) { return false; }
    }

    private static int port(URI uri) {
        return uri.getPort() != -1 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
    }
}
