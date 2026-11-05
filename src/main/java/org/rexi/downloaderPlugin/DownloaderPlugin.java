package org.rexi.downloaderPlugin;

import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public class DownloaderPlugin extends JavaPlugin {

    private static DownloaderPlugin instance;
    private DownloadTask currentDownloadTask;

    @Override
    public void onEnable() {
        instance = this;
        this.getCommand("startdownload").setExecutor(new DownloadCommand(this));
        this.getCommand("cancelDownload").setExecutor(new CancelDownloadCommand(this));
        this.getCommand("statusdownload").setExecutor(new StatusDownloadCommand(this));
        getLogger().info("DownloaderPlugin activado.");
    }

    @Override
    public void onDisable() {
        if (currentDownloadTask != null && !currentDownloadTask.isCancelled()) {
            currentDownloadTask.cancel();
        }
        getLogger().info("DownloaderPlugin desactivado.");
    }

    public static DownloaderPlugin getInstance() {
        return instance;
    }

    public DownloadTask getCurrentDownloadTask() {
        return currentDownloadTask;
    }

    public void setCurrentDownloadTask(DownloadTask task) {
        this.currentDownloadTask = task;
    }
}
