package com.jip.sslitematica;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Decides who can use blueprints: only operators, or everyone if the server owner has set that. */
final class Access {
    private static final Path SETTINGS = FabricLoader.getInstance().getConfigDir().resolve("sslitematica/settings.properties");
    private static final String KEY = "who-can-use";
    private static final String OPERATORS = "operators";
    private static final String EVERYONE = "everyone";

    private static boolean forEveryone;

    private Access() {
    }

    static boolean mayUse(ServerPlayer player) {
        return mayUse(player.createCommandSourceStack());
    }

    static boolean mayUse(CommandSourceStack source) {
        return forEveryone || Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(source);
    }

    /** Reads the choice, and writes the file the first time. Anything unclear means only operators. */
    static void load() {
        forEveryone = false;
        try {
            if (!Files.exists(SETTINGS)) {
                writeDefaults();
                return;
            }
            Properties settings = new Properties();
            try (Reader reader = Files.newBufferedReader(SETTINGS)) {
                settings.load(reader);
            }
            forEveryone = isForEveryone(settings.getProperty(KEY, OPERATORS));
        } catch (IOException | IllegalArgumentException e) {
            SSLitematica.LOGGER.warn("Could not read {}, so only operators can use blueprints", SETTINGS, e);
        }
        SSLitematica.LOGGER.info("Blueprints can be used by {}", forEveryone ? EVERYONE : OPERATORS);
    }

    static boolean isForEveryone(String choice) {
        String clean = choice.strip();
        if (clean.equalsIgnoreCase(EVERYONE)) return true;
        if (clean.equalsIgnoreCase(OPERATORS)) return false;
        throw new IllegalArgumentException(KEY + " has to be " + OPERATORS + " or " + EVERYONE + ", not " + clean);
    }

    private static void writeDefaults() throws IOException {
        Files.createDirectories(SETTINGS.getParent());
        Properties settings = new Properties();
        settings.setProperty(KEY, OPERATORS);
        try (Writer writer = Files.newBufferedWriter(SETTINGS)) {
            settings.store(writer, """
                    Who can use /blueprint: operators or everyone. Restart the server after changing this.
                    They can also upload files, if the upload page can be reached (see upload.properties).""");
        }
    }
}
