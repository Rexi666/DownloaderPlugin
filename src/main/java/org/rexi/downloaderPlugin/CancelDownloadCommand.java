package org.rexi.downloaderPlugin;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;

public class CancelDownloadCommand implements CommandExecutor {

    private final DownloaderPlugin plugin;

    public CancelDownloadCommand(DownloaderPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) {
            sender.sendMessage("§cEste comando solo puede ejecutarse desde la consola.");
            return true;
        }

        DownloadTask task = plugin.getCurrentDownloadTask();
        if (task != null && !task.isCancelled()) {
            task.cancel();
            sender.sendMessage("§aDescarga cancelada.");
        } else {
            sender.sendMessage("§eNo hay ninguna descarga activa.");
        }

        return true;
    }
}
