package ign.minecraft.fabric;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;

final class GeoHttp {
    static byte[] get(URI uri, int maximum) throws IOException, InterruptedException {
        return get(uri, maximum, 15_000);
    }

    static byte[] get(URI uri, int maximum, int readTimeoutMillis) throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException();
        }
        var connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(readTimeoutMillis);
        connection.setRequestProperty("User-Agent", "Minalac-Fabric/0.4 (+https://github.com/ignfab-minalac/minalac)");
        try {
            if (connection.getResponseCode() != 200) {
                throw new IOException(uri.getHost() + " HTTP " + connection.getResponseCode());
            }
            try (var input = connection.getInputStream()) {
                byte[] result = input.readNBytes(maximum + 1);
                if (result.length > maximum) {
                    throw new IOException("Réponse trop volumineuse de " + uri.getHost());
                }
                return result;
            }
        } finally {
            connection.disconnect();
        }
    }

    private GeoHttp() {}
}
