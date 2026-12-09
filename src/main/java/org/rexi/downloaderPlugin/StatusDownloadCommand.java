package org.rexi.downloaderPlugin;

import org.bukkit.command.*;

public class StatusDownloadCommand implements CommandExecutor {

    private final DownloaderPlugin plugin;

    public StatusDownloadCommand(DownloaderPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) {
            sender.sendMessage("§cEste comando solo puede ejecutarse desde la consola.");
            return true;
        }

        DownloadTask task = plugin.getCurrentDownloadTask();
        if (task == null || task.isCancelled()) {
            sender.sendMessage("§eNo hay ninguna descarga en curso.");
            return true;
        }

        long downloaded = task.getDownloadedBytes();
        long total = task.getTotalBytes();
        int percent = task.getProgressPercent();
        String bar = createProgressBar(percent);

        double downloadedMB = downloaded / 1_000_000.0;
        double totalMB = total / 1_000_000.0;
        double downloadedGB = downloaded / 1_000_000_000.0;
        double totalGB = total / 1_000_000_000.0;

        String mensaje;
        if (total > 0) {
            mensaje = String.format("§a%s %d%% (%.2f MB - %.2f GB / %.2f MB - %.2f GB)",
                    bar, percent, downloadedMB, downloadedGB, totalMB, totalGB);
        } else {
            mensaje = String.format("§a%s ?%% (%.2f MB - %.2f GB / ? MB - ? GB)",
                    bar, downloadedMB, downloadedGB);
        }

        sender.sendMessage(mensaje);
        return true;
    }

    private String createProgressBar(int percent) {
        int totalBars = 20;
        int filledBars = percent < 0 ? 0 : (percent * totalBars) / 100;
        int emptyBars = totalBars - filledBars;

        return "[" +
                "█".repeat(filledBars) +
                "░".repeat(emptyBars) +
                "]";
    }
}
