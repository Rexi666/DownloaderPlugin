package org.rexi.downloaderPlugin;

import org.bukkit.command.*;

public class DownloadCommand implements CommandExecutor {

    private final DownloaderPlugin plugin;

    public DownloadCommand(DownloaderPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) {
            sender.sendMessage("§cEste comando solo puede ejecutarse desde la consola.");
            return true;
        }

        if (args.length != 1) {
            sender.sendMessage("§cUso: /startdownload <url>");
            return true;
        }

        if (plugin.getCurrentDownloadTask() != null) {
            sender.sendMessage("§cYa hay una descarga en curso. Usa /cancelDownload primero.");
            return true;
        }

        String urlString = args[0];
        sender.sendMessage("§eRecibiendo URL: " + urlString);
        plugin.setCurrentDownloadTask(new DownloadTask(plugin, sender, urlString));
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, plugin.getCurrentDownloadTask());

        return true;
    }
}
