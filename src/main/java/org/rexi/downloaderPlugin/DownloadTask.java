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
    private volatile long downloadSpeedBytesPerSec = 0; // Bytes/s
    private volatile int connectedPeers = 0;
    private volatile int connectedSeeds = 0;
    private volatile String torrentStateText = "";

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

            long lastSpeedTime = System.currentTimeMillis();
            long bytesSinceLastCheck = 0;

            try (InputStream in = connection.getInputStream();
                 OutputStream out = Files.newOutputStream(outputFile)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while (!cancelled && (bytesRead = in.read(buffer)) != -1) {
                    out.write(buffer, 0, bytesRead);
                    downloadedBytes += bytesRead;
                    bytesSinceLastCheck += bytesRead;

                    long now = System.currentTimeMillis();
                    long elapsed = now - lastSpeedTime;
                    if (elapsed >= 1000L) {
                        downloadSpeedBytesPerSec = (bytesSinceLastCheck * 1000L) / elapsed;
                        bytesSinceLastCheck = 0;
                        lastSpeedTime = now;
                    }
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
        File saveDir = downloadDirectory.toAbsolutePath().toFile();
        SessionManager session = new SessionManager();

        // Guardar referencias fuertes para evitar que el GC libere objetos SWIG
        AtomicReference<Throwable> nativeError = new AtomicReference<>();
        java.util.concurrent.CountDownLatch finishedLatch = new java.util.concurrent.CountDownLatch(1);

        AlertListener listener = new AlertListener() {
            @Override
            public int[] types() {
                return new int[]{
                        AlertType.ADD_TORRENT.swig(),
                        AlertType.STATE_UPDATE.swig(),
                        AlertType.TORRENT_FINISHED.swig(),
                        AlertType.TORRENT_ERROR.swig()
                };
            }

            @Override
            public void alert(Alert<?> alert) {
                try {
                    AlertType type = alert.type();
                    if (type == AlertType.ADD_TORRENT) {
                        ((AddTorrentAlert) alert).handle().resume();
                    } else if (type == AlertType.STATE_UPDATE) {
                        java.util.List<TorrentStatus> statuses = ((org.libtorrent4j.alerts.StateUpdateAlert) alert).status();
                        if (!statuses.isEmpty()) {
                            TorrentStatus st = statuses.get(0);
                            downloadedBytes = st.totalWantedDone();
                            totalBytes = st.totalWanted();
                            downloadSpeedBytesPerSec = st.downloadPayloadRate(); // Velocidad real de descarga en B/s
                            connectedPeers = st.numPeers();
                            connectedSeeds = st.numSeeds();
                            torrentStateText = st.state().name(); // Ej: DOWNLOADING_METADATA, CHECKING_FILES, DOWNLOADING
                            if (st.isFinished()) {
                                finishedLatch.countDown();
                            }
                        }
                    } else if (type == AlertType.TORRENT_FINISHED) {
                        finishedLatch.countDown();
                    } else if (type == AlertType.TORRENT_ERROR) {
                        nativeError.set(new IOException("Error en torrent: " + alert.message()));
                        finishedLatch.countDown();
                    }
                } catch (Throwable t) {
                    nativeError.set(t);
                    finishedLatch.countDown();
                }
            }
        };

        session.addListener(listener);

        try {
            org.libtorrent4j.SettingsPack sp = new org.libtorrent4j.SettingsPack();
            sp.setBoolean(org.libtorrent4j.swig.settings_pack.bool_types.enable_upnp.swigValue(), false);
            sp.setBoolean(org.libtorrent4j.swig.settings_pack.bool_types.enable_natpmp.swigValue(), false);

            // 1. Limitar conexiones máximas (evita abrir 200+ sockets y buffers nativos)
            sp.setInteger(org.libtorrent4j.swig.settings_pack.int_types.connections_limit.swigValue(), 60);

            // 2. Limitar cola de escritura en disco en RAM (en bytes: 4 MB) y buffer de envío (2 MB)
            sp.setInteger(org.libtorrent4j.swig.settings_pack.int_types.max_queued_disk_bytes.swigValue(), 4 * 1024 * 1024);
            sp.setInteger(org.libtorrent4j.swig.settings_pack.int_types.send_buffer_watermark.swigValue(), 2 * 1024 * 1024);

            session.start(new org.libtorrent4j.SessionParams(sp));

            if (magnetUri != null) {
                plugin.getLogger().info("Iniciando descarga torrent desde enlace magnet.");
                org.libtorrent4j.AddTorrentParams params = org.libtorrent4j.AddTorrentParams.parseMagnetUri(magnetUri);
                params.setSavePath(saveDir.getAbsolutePath());
                org.libtorrent4j.swig.error_code ec = new org.libtorrent4j.swig.error_code();
                session.swig().add_torrent(params.swig(), ec);
                if (ec.value() != 0) {
                    throw new IOException("Error al añadir magnet: " + ec.message());
                }
            } else {
                plugin.getLogger().info("Iniciando descarga torrent desde archivo .torrent.");
                session.download(new TorrentInfo(torrentFile), saveDir);
            }

            // En lugar de llamar a handle.isValid(), pedimos actualizaciones de estado de forma segura
            while (!cancelled && finishedLatch.getCount() > 0) {
                session.postTorrentUpdates();
                Thread.sleep(1000L);
            }

            if (nativeError.get() != null) {
                throw new Exception(nativeError.get());
            }
        } finally {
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
        long speed = downloadSpeedBytesPerSec;

        double downloadedMB = downloaded / 1_000_000.0;
        double totalMB = total / 1_000_000.0;
        double downloadedGB = downloaded / 1_000_000_000.0;
        double totalGB = total / 1_000_000_000.0;

        String bar = createProgressBar(percent);
        String speedText = formatSpeed(speed);
        String etaText = formatEta(total - downloaded, speed);

        String peerInfo = "";
        if (urlString.regionMatches(true, 0, "magnet:", 0, 7) || urlString.toLowerCase().endsWith(".torrent")) {
            peerInfo = String.format(" | §bPeers: %d (%d seeds)§r", connectedPeers, connectedSeeds);
            if (!torrentStateText.isEmpty() && speed == 0 && downloaded == 0) {
                peerInfo += " §7[" + torrentStateText + "]§r";
            }
        }

        if (total > 0) {
            return String.format("[§a%s§r] §a%d%% (%.2f MB - %.2f GB / %.2f MB - %.2f GB) §e| %s | ETA: %s§r%s",
                    bar, percent, downloadedMB, downloadedGB, totalMB, totalGB, speedText, etaText, peerInfo);
        } else {
            return String.format("[§a%s§r] §a?%% (%.2f MB - %.2f GB / ? MB - ? GB) §e| %s | ETA: ?§r%s",
                    bar, downloadedMB, downloadedGB, speedText, peerInfo);
        }
    }

    private String formatSpeed(long bytesPerSec) {
        if (bytesPerSec <= 0) return "0.00 KB/s";
        if (bytesPerSec >= 1_000_000) {
            return String.format("%.2f MB/s", bytesPerSec / 1_000_000.0);
        }
        return String.format("%.2f KB/s", bytesPerSec / 1_000.0);
    }

    private String formatEta(long remainingBytes, long bytesPerSec) {
        if (remainingBytes <= 0 || bytesPerSec <= 0) {
            return "∞";
        }
        long totalSeconds = remainingBytes / bytesPerSec;
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;

        if (hours > 0) {
            return String.format("%dh %02dm %02ds", hours, minutes, seconds);
        } else if (minutes > 0) {
            return String.format("%dm %02ds", minutes, seconds);
        } else {
            return String.format("%ds", seconds);
        }
    }

    private String createProgressBar(int percent) {
        int totalBars = 20;
        int filledBars = percent < 0 ? 0 : (percent * totalBars) / 100;
        int emptyBars = totalBars - filledBars;

        return "█".repeat(filledBars) + "░".repeat(emptyBars);
    }

}
