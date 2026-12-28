package com.jip.sslitematica;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * A small web page for uploading blueprints, because a normal Minecraft client can't send files.
 * Every player gets their own secret link. It stops working when they leave.
 * By default only this computer can reach the page; that can be changed in upload.properties.
 */
final class UploadServer {
    private static final Path SETTINGS = FabricLoader.getInstance().getConfigDir().resolve("sslitematica/upload.properties");
    private static final String PAGE_FILE = "/upload.html";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<String, UUID> PLAYER_BY_KEY = new ConcurrentHashMap<>();
    /** A file has to fit in memory while it is checked, so only take a few at a time. */
    private static final Semaphore UPLOADS = new Semaphore(2);

    private static MinecraftServer minecraft;
    private static HttpServer web;
    private static ExecutorService threads;
    private static String address;

    private UploadServer() {
    }

    static void start(MinecraftServer server) {
        minecraft = server;
        try {
            Properties settings = readSettings();
            if (!Boolean.parseBoolean(settings.getProperty("enabled"))) return;
            address = settings.getProperty("address").replaceAll("/+$", "");
            URI.create(address);
            int port = Integer.parseInt(settings.getProperty("port").trim());
            HttpServer created = HttpServer.create(new InetSocketAddress(settings.getProperty("listen-on").trim(), port), 0);
            threads = Executors.newVirtualThreadPerTaskExecutor();
            created.setExecutor(threads);
            created.createContext("/", UploadServer::handle);
            created.start();
            web = created;
            SSLitematica.LOGGER.info("Blueprints can be uploaded through {}", address);
        } catch (IOException | IllegalArgumentException e) {
            SSLitematica.LOGGER.warn("Uploading blueprints is off, because the upload page could not start", e);
        }
    }

    static void stop() {
        if (web != null) {
            web.stop(0);
            threads.shutdownNow();
        }
        web = null;
        PLAYER_BY_KEY.clear();
    }

    /** The player's own link, or empty if uploading is off. */
    static Optional<URI> linkFor(ServerPlayer player) {
        if (web == null || !canReach(player)) return Optional.empty();
        String key = PLAYER_BY_KEY.entrySet().stream()
                .filter(entry -> entry.getValue().equals(player.getUUID()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (key == null) {
            byte[] bytes = new byte[24];
            RANDOM.nextBytes(bytes);
            key = HexFormat.of().formatHex(bytes);
            PLAYER_BY_KEY.put(key, player.getUUID());
        }
        return Optional.of(URI.create(address + "/" + key));
    }

    /** With the standard settings only this computer can open the page, so friends who join from elsewhere get no link. */
    private static boolean canReach(ServerPlayer player) {
        return !web.getAddress().getAddress().isLoopbackAddress()
                || player.connection.getRemoteAddress() instanceof InetSocketAddress from && from.getAddress().isLoopbackAddress();
    }

    static void forget(ServerPlayer player) {
        PLAYER_BY_KEY.values().remove(player.getUUID());
    }

    /** GET shows the page, POST to the same address uploads a file. */
    private static void handle(HttpExchange exchange) {
        try (exchange) {
            UUID player = PLAYER_BY_KEY.get(exchange.getRequestURI().getPath().substring(1));
            if (player == null) {
                answer(exchange, 404, "This link doesn't work anymore. Open /blueprint in the game for a new one.");
            } else if (exchange.getRequestMethod().equals("GET")) {
                showPage(exchange);
            } else if (exchange.getRequestMethod().equals("POST")) {
                receiveFile(exchange, player);
            } else {
                answer(exchange, 405, "That doesn't work here");
            }
        } catch (IOException e) {
            // The browser closed the connection, so there is nobody left to tell.
        } catch (RuntimeException e) {
            SSLitematica.LOGGER.error("Something went wrong on the upload page", e);
        }
    }

    private static void showPage(HttpExchange exchange) throws IOException {
        byte[] page;
        try (InputStream file = UploadServer.class.getResourceAsStream(PAGE_FILE)) {
            page = file.readAllBytes();
        }
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        // The address holds the secret key, so don't let it end up anywhere else.
        exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Frame-Options", "DENY");
        send(exchange, 200, page);
    }

    private static void receiveFile(HttpExchange exchange, UUID playerId) throws IOException {
        if (!UPLOADS.tryAcquire()) {
            answer(exchange, 503, "Somebody else is uploading, try again in a moment");
            return;
        }
        try {
            String query = exchange.getRequestURI().getRawQuery();
            if (query == null || !query.startsWith("name=")) throw new IOException("The file has no name");
            String name = URLDecoder.decode(query.substring("name=".length()), StandardCharsets.UTF_8);
            // One byte more than allowed is enough to know that it's too big.
            byte[] content = exchange.getRequestBody().readNBytes(LitematicReader.MAX_FILE_BYTES + 1);
            if (content.length > LitematicReader.MAX_FILE_BYTES) throw new IOException(LitematicReader.TOO_BIG);
            // They may have left or lost their permission since they got the link.
            if (!minecraft.submit(() -> mayUpload(playerId)).join()) throw new IOException("You can't upload blueprints");

            String file = BlueprintLibrary.save(name, content);
            SSLitematica.LOGGER.info("{} uploaded {}", playerId, file);
            minecraft.execute(() -> announce(playerId, file));
            answer(exchange, 200, "Saved as " + file);
        } catch (IOException | IllegalArgumentException e) {
            answer(exchange, 400, e.getMessage());
        } finally {
            UPLOADS.release();
        }
    }

    private static boolean mayUpload(UUID playerId) {
        ServerPlayer player = minecraft.getPlayerList().getPlayer(playerId);
        return player != null && Access.mayUse(player);
    }

    private static void announce(UUID playerId, String file) {
        ServerPlayer player = minecraft.getPlayerList().getPlayer(playerId);
        if (player != null) {
            player.sendSystemMessage(Component.literal("Uploaded " + file + " ").append(Component.literal("[Load it]")
                    .withStyle(style -> style.withColor(ChatFormatting.AQUA)
                            .withClickEvent(new ClickEvent.RunCommand("/blueprint load " + file)))));
        }
        BlueprintMenu.refreshAll(minecraft);
    }

    private static void answer(HttpExchange exchange, int status, String text) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        send(exchange, status, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange exchange, int status, byte[] content) throws IOException {
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, content.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(content);
        }
    }

    /** Writes the file with the standard settings the first time. */
    private static Properties readSettings() throws IOException {
        Properties settings = new Properties();
        settings.setProperty("enabled", "true");
        settings.setProperty("listen-on", "127.0.0.1");
        settings.setProperty("port", "8124");
        settings.setProperty("address", "http://127.0.0.1:8124");
        if (Files.exists(SETTINGS)) {
            try (Reader reader = Files.newBufferedReader(SETTINGS)) {
                settings.load(reader);
            }
        } else {
            Files.createDirectories(SETTINGS.getParent());
            try (Writer writer = Files.newBufferedWriter(SETTINGS)) {
                settings.store(writer, """
                        The web page for uploading blueprints.
                        With listen-on=127.0.0.1 only this computer can open it. For a server that others play on,
                        set listen-on=0.0.0.0, open the port, and set address to what players should open in their browser.""");
            }
        }
        return settings;
    }
}
