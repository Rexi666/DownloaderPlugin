package org.rexi.downloaderPlugin;

import org.bukkit.command.CommandSender;
import org.libtorrent4j.AlertListener;
import org.libtorrent4j.SessionManager;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.TorrentStatus;
import org.libtorrent4j.alerts.AddTorrentAlert;
import org.libtorrent4j.alerts.Alert;
import org.libtorrent4j.alerts.AlertType;
import org.libtorrent4j.swig.torrent_flags_t;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;

public class DownloadTask implements Runnable {

    private final DownloaderPlugin plugin;
    private final CommandSender sender;
    private final String urlString;
    private volatile boolean cancelled = false;
    private volatile long totalBytes = -1;
    private volatile long downloadedBytes = 0;
    private volatile HttpURLConnection activeConnection;

    public DownloadTask(DownloaderPlugin plugin, CommandSender sender, String urlString) {
        this.plugin = plugin;
        this.sender = sender;
        this.urlString = urlString;
    }

    @Override
    public void run() {
        int taskId = plugin.getServer().getScheduler().scheduleSyncRepeatingTask(plugin, () -> {
            if (!cancelled) {
                sender.sendMessage(getStatusMessage());
            }
        }, 0L, 200L); // cada 200 ticks = 10 segundos

        try {
            Path downloadDirectory = Paths.get("plugins", "Descargas");
            Files.createDirectories(downloadDirectory);

            if (urlString.regionMatches(true, 0, "magnet:", 0, "magnet:".length())) {
                downloadTorrent(urlString, null, downloadDirectory);
            } else {
                URI source = URI.create(urlString);
                if (!"http".equalsIgnoreCase(source.getScheme())
                        && !"https".equalsIgnoreCase(source.getScheme())) {
                    throw new IOException("La URL debe usar HTTP o HTTPS, o ser un enlace magnet.");
                }

                if (source.getPath() != null && source.getPath().toLowerCase().endsWith(".torrent")) {
                    Path dataDirectory = plugin.getDataFolder().toPath();
                    Files.createDirectories(dataDirectory);
                    Path torrentFile = Files.createTempFile(dataDirectory, "torrent-", ".torrent");
                    try {
                        downloadHttp(source.toURL(), torrentFile);
                        if (!cancelled) {
                            downloadTorrent(null, torrentFile.toFile(), downloadDirectory);
                        }
                    } finally {
                        Files.deleteIfExists(torrentFile);
                    }
                } else {
                    Path sourcePath = Paths.get(source.getPath() == null ? "" : source.getPath());
                    Path sourceFileName = sourcePath.getFileName();
                    String fileName = sourceFileName == null ? "" : sourceFileName.toString();
                    if (fileName.isBlank()) {
                        fileName = "download";
                    }
                    downloadHttp(source.toURL(), downloadDirectory.resolve(fileName));
                }
            }

            if (!cancelled) {
                plugin.getLogger().info("Descarga completada.");
                sendMessage("§aDescarga completada.");
            }
        } catch (Exception e) {
            if (!cancelled) {
                plugin.getLogger().log(Level.SEVERE, "Error al descargar: " + e.getMessage(), e);
                sendMessage("§cError al descargar: " + e.getMessage());
            }
        } finally {
            plugin.getServer().getScheduler().cancelTask(taskId);
            plugin.setCurrentDownloadTask(null);
        }
    }

    private void downloadHttp(URL url, Path outputFile) throws IOException {
        Files.createDirectories(outputFile.getParent());
        plugin.getLogger().info("Iniciando descarga de: " + outputFile.getFileName());

        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        activeConnection = connection;
        try {
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.connect();
            totalBytes = connection.getContentLengthLong();

            try (InputStream in = connection.getInputStream();
                 OutputStream out = Files.newOutputStream(outputFile)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while (!cancelled && (bytesRead = in.read(buffer)) != -1) {
                    out.write(buffer, 0, bytesRead);
                    downloadedBytes += bytesRead;
                }
            }

            if (cancelled) {
                Files.deleteIfExists(outputFile);
                plugin.getLogger().info("Descarga cancelada.");
            }
        } finally {
            activeConnection = null;
            connection.disconnect();
        }
    }

    private void downloadTorrent(String magnetUri, File torrentFile, Path downloadDirectory) throws Exception {
        SessionManager session = new SessionManager();
        AtomicReference<TorrentHandle> torrentHandle = new AtomicReference<>();

        // 1. Guardar referencia fuerte al listener para evitar que el GC libere el puntero SWIG
        AlertListener listener = new AlertListener() {
            @Override
            public int[] types() {
                return null;
            }

            @Override
            public void alert(Alert<?> alert) {
                try {
                    if (alert.type() == AlertType.ADD_TORRENT) {
                        TorrentHandle handle = ((AddTorrentAlert) alert).handle();
                        torrentHandle.set(handle);
                        handle.resume();
                    }
                } catch (Throwable t) {
                    plugin.getLogger().log(Level.WARNING, "Error en alerta de libtorrent", t);
                }
            }
        };

        session.addListener(listener);

        try {
            // 2. Desactivar UPnP/NAT-PMP mediante settings_pack.bool_types
            org.libtorrent4j.SettingsPack sp = new org.libtorrent4j.SettingsPack();
            sp.setBoolean(org.libtorrent4j.swig.settings_pack.bool_types.enable_upnp.swigValue(), false);
            sp.setBoolean(org.libtorrent4j.swig.settings_pack.bool_types.enable_natpmp.swigValue(), false);
            session.start(new org.libtorrent4j.SessionParams(sp));

            File saveDir = downloadDirectory.toAbsolutePath().toFile();
            TorrentInfo torrentInfo;

            if (magnetUri != null) {
                plugin.getLogger().info("Obteniendo metadatos del enlace magnet (puede tardar unos segundos)...");
                // Descarga los metadatos del magnet (timeout de 60 segundos) y crea el TorrentInfo
                byte[] metadata = session.fetchMagnet(magnetUri, 60, saveDir);
                if (metadata == null) {
                    throw new IOException("No se pudieron obtener los metadatos del enlace magnet (tiempo agotado o sin peers).");
                }
                torrentInfo = TorrentInfo.bdecode(metadata);
                plugin.getLogger().info("Metadatos obtenidos. Iniciando descarga de: " + torrentInfo.name());
            } else {
                plugin.getLogger().info("Iniciando descarga torrent desde archivo .torrent.");
                torrentInfo = new TorrentInfo(torrentFile);
            }

            // 3. Ahora ambos casos usan download(TorrentInfo, File) de forma segura
            session.download(torrentInfo, saveDir);

            while (!cancelled) {
                TorrentHandle handle = torrentHandle.get();
                if (handle != null && handle.isValid()) {
                    TorrentStatus status = handle.status();
                    downloadedBytes = status.totalWantedDone();
                    totalBytes = status.totalWanted();
                    if (status.isFinished()) {
                        break;
                    }
                }
                Thread.sleep(1000L);
            }
        } finally {
            // 4. Eliminar el listener explícitamente antes de detener la sesión nativa
            session.removeListener(listener);
            session.stop();
        }
    }

    private void sendMessage(String message) {
        if (plugin.isEnabled()) {
            plugin.getServer().getScheduler().runTask(plugin, () -> sender.sendMessage(message));
        }
    }

    public void cancel() {
        this.cancelled = true;
        HttpURLConnection connection = activeConnection;
        if (connection != null) {
            connection.disconnect();
        }
    }

    public boolean isCancelled() {
        return cancelled;
    }

    public long getDownloadedBytes() {
        return downloadedBytes;
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public int getProgressPercent() {
        if (totalBytes <= 0) return -1;
        return (int) Math.min(100, downloadedBytes * 100.0 / totalBytes);
    }

    private String getStatusMessage() {
        int percent = getProgressPercent();
        long downloaded = getDownloadedBytes();
        long total = getTotalBytes();

        double downloadedMB = downloaded / 1_000_000.0;
        double totalMB = total / 1_000_000.0;
        double downloadedGB = downloaded / 1_000_000_000.0;
        double totalGB = total / 1_000_000_000.0;

        String bar = createProgressBar(percent);

        if (total > 0) {
            return String.format("[§a%s§r] §a%d%% (%.2f MB - %.2f GB / %.2f MB - %.2f GB)",
                    bar, percent, downloadedMB, downloadedGB, totalMB, totalGB);
        } else {
            return String.format("[§a%s§r] §a?%% (%.2f MB - %.2f GB / ? MB - ? GB)",
                    bar, downloadedMB, downloadedGB);
        }
    }

    private String createProgressBar(int percent) {
        int totalBars = 20;
        int filledBars = percent < 0 ? 0 : (percent * totalBars) / 100;
        int emptyBars = totalBars - filledBars;

        return "█".repeat(filledBars) + "░".repeat(emptyBars);
    }

}
