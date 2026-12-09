package org.rexi.downloaderPlugin;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public class DownloaderPlugin extends JavaPlugin {

    private static DownloaderPlugin instance;
    private volatile DownloadTask currentDownloadTask;

    @Override
    public void onEnable() {
        instance = this;
        if (!setupLibtorrentNatives()) {
            getLogger().severe("No se pudieron cargar las librerías nativas de libtorrent4j.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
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

    private boolean setupLibtorrentNatives() {
        String os = System.getProperty("os.name").toLowerCase();
        String arch = System.getProperty("os.arch").toLowerCase();

        String jarPath;
        String libFileName;

        if (os.contains("win")) {
            jarPath = "/lib/x86_64/torrent4j.dll";
            libFileName = "torrent4j.dll";
        } else if (os.contains("mac")) {
            jarPath = arch.contains("aarch64") || arch.contains("arm")
                    ? "/lib/arm64/libtorrent4j.dylib"
                    : "/lib/x86_64/libtorrent4j.dylib";
            libFileName = "libtorrent4j.dylib";
        } else {
            // Linux (VPS / Pterodactyl)
            jarPath = arch.contains("aarch64") || arch.contains("arm")
                    ? "/lib/arm64/libtorrent4j.so"
                    : "/lib/x86_64/libtorrent4j.so";
            libFileName = "libtorrent4j.so";
        }

        File nativesDir = new File(getDataFolder(), "natives");
        if (!nativesDir.exists() && !nativesDir.mkdirs()) {
            return false;
        }

        File extractedLib = new File(nativesDir, libFileName);

        try (InputStream in = getClass().getResourceAsStream(jarPath)) {
            if (in == null) {
                getLogger().severe("No se encontró el binario nativo dentro del JAR en: " + jarPath);
                return false;
            }
            Files.copy(in, extractedLib.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            e.printStackTrace();
            return false;
        }

        // Fuerza a libtorrent4j a cargar el archivo extraído en lugar de buscar en java.library.path
        System.setProperty("libtorrent4j.jni.path", extractedLib.getAbsolutePath());
        return true;
    }
}
