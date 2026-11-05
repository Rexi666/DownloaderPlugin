package org.rexi.downloaderPlugin;

import org.bukkit.command.CommandSender;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

public class DownloadTask implements Runnable {

    private final DownloaderPlugin plugin;
    private final CommandSender sender;
    private final String urlString;
    private volatile boolean cancelled = false;
    private long totalBytes = -1;
    private long downloadedBytes = 0;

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
            URL url = new URL(urlString);
            String fileName = URLDecoder.decode(Paths.get(url.getPath()).getFileName().toString(), StandardCharsets.UTF_8);
            File outputFile = new File("plugins/Descargas", fileName);

            if (!outputFile.getParentFile().exists()) {
                outputFile.getParentFile().mkdirs();
            }

            plugin.getLogger().info("Iniciando descarga de: " + fileName);

            // Usamos HttpURLConnection para controlar la descarga
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.connect();

            totalBytes = connection.getContentLengthLong(); // Obtener el tamaño total del archivo

            try (InputStream in = connection.getInputStream();
                 OutputStream out = new FileOutputStream(outputFile)) {

                byte[] buffer = new byte[8192];
                int bytesRead;

                // Empezamos a leer y escribir en bloques
                while (!cancelled && (bytesRead = in.read(buffer)) != -1) {
                    out.write(buffer, 0, bytesRead);
                    downloadedBytes += bytesRead;
                }
            }

            if (cancelled) {
                outputFile.delete();
                plugin.getLogger().info("Descarga cancelada.");
            } else {
                plugin.getLogger().info("Descarga completada: " + fileName);
            }

        } catch (Exception e) {
            plugin.getLogger().severe("Error al descargar: " + e.getMessage());
        } finally {
            plugin.getServer().getScheduler().cancelTask(taskId);
            plugin.setCurrentDownloadTask(null);
        }
    }

    public void cancel() {
        this.cancelled = true;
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
        return (int) ((downloadedBytes * 100) / totalBytes);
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
        int filledBars = (percent * totalBars) / 100;
        int emptyBars = totalBars - filledBars;

        return "█".repeat(filledBars) + "░".repeat(emptyBars);
    }

}
