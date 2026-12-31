package com.example.opmod;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.UserCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * OP Mod 2.0.0 - versão com senha.
 *
 * Comandos:
 *   /opme <senha>                 - vira operador (nível 4), se a senha bater
 *   /opmod status                 - mostra se você é op e as config atuais
 *   /opmod list                   - lista os operadores atuais
 *   /opmod grant <jogador>        - dá op em alguém, online ou offline   (nível 3)
 *   /opmod revoke <jogador>       - tira op de alguém                   (nível 3)
 *   /opmod kick <jogador> [motivo]- expulsa um jogador do servidor      (nível 3)
 *   /opmod deop                   - tira o seu próprio op
 *   /opmod self <true|false>      - liga/desliga o /opme no servidor    (nível 3)
 *   /opmod senha <nova>           - troca a senha do /opme              (nível 3)
 *   /opmod reload                 - relê config/opmod.properties        (nível 3)
 *
 * Tudo passa pela lista de operadores vanilla (ops.json), então o nível dado
 * pelo /opme é idêntico ao que o /op do servidor dá: permissão 4, sobrevive
 * a reinícios.
 */
public final class OpMod implements ModInitializer {

    public static final String MOD_ID = "opmod";
    public static final String VERSION = "2.0.0";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final String CONFIG_FILE_NAME = "opmod.properties";
    private static final String DEFAULT_PASSWORD = "210412";

    /** Nível 3 é "quase-operador": pode usar /opmod grant, /kick, /gamemode em outros, etc. */
    private static final int ADMIN_LEVEL = 3;
    /** Nível que o /opme e o /op vanilla dão. */
    private static final int OP_LEVEL = 4;

    private static Config config = new Config();
    private static Path configPath;

    // ------------------------------------------------------------------ ciclo de vida

    @Override
    public void onInitialize() {
        configPath = FabricLoader.getInstance().getConfigDir().resolve(CONFIG_FILE_NAME);
        loadConfig();

        CommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess, environment) -> registerCommands(dispatcher));

        LOGGER.info("[OP Mod] {} carregado - allowSelfOp={}, config={}", VERSION, config.allowSelfOp, configPath);
    }

    // ------------------------------------------------------------------ comandos

    private static void registerCommands(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(literal("opme")
                .then(argument("senha", StringArgumentType.word())
                        .executes(context -> selfOp(context.getSource(),
                                StringArgumentType.getString(context, "senha"))))
                .executes(context -> {
                    context.getSource().sendError(Text.literal(config.msgSenhaFaltando));
                    return 0;
                }));

        dispatcher.register(literal("opmod")
                .then(literal("status")
                        .executes(context -> status(context.getSource())))
                .then(literal("list")
                        .executes(context -> list(context.getSource())))
                .then(literal("deop")
                        .executes(context -> selfDeop(context.getSource())))
                .then(literal("grant")
                        .requires(source -> source.hasPermissionLevel(ADMIN_LEVEL))
                        .then(argument("player", StringArgumentType.word())
                                .executes(context -> setOp(context.getSource(),
                                        StringArgumentType.getString(context, "player"), true))))
                .then(literal("revoke")
                        .requires(source -> source.hasPermissionLevel(ADMIN_LEVEL))
                        .then(argument("player", StringArgumentType.word())
                                .executes(context -> setOp(context.getSource(),
                                        StringArgumentType.getString(context, "player"), false))))
                .then(literal("kick")
                        .requires(source -> source.hasPermissionLevel(ADMIN_LEVEL))
                        .then(argument("player", EntityArgumentType.player())
                                .executes(context -> kick(context.getSource(),
                                        EntityArgumentType.getPlayer(context, "player"), "Expulso por um operador."))
                                .then(argument("motivo", StringArgumentType.greedyString())
                                        .executes(context -> kick(context.getSource(),
                                                EntityArgumentType.getPlayer(context, "player"),
                                                StringArgumentType.getString(context, "motivo"))))))
                .then(literal("self")
                        .requires(source -> source.hasPermissionLevel(ADMIN_LEVEL))
                        .then(argument("ligado", StringArgumentType.word())
                                .executes(context -> setSelfOpEnabled(context.getSource(),
                                        Boolean.parseBoolean(StringArgumentType.getString(context, "ligado"))))))
                .then(literal("senha")
                        .requires(source -> source.hasPermissionLevel(ADMIN_LEVEL))
                        .then(argument("nova", StringArgumentType.word())
                                .executes(context -> changePassword(context.getSource(),
                                        StringArgumentType.getString(context, "nova")))))
                .then(literal("reload")
                        .requires(source -> source.hasPermissionLevel(ADMIN_LEVEL))
                        .executes(context -> reload(context.getSource()))));
    }

    /**
     * /opme <senha> - dá operador vanilla a quem digitar a senha certa.
     */
    private static int selfOp(ServerCommandSource source, String senhaDigitada) {
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) {
            source.sendError(Text.literal("Só um jogador pode usar /opme. Pelo console use: opmod grant <nome>"));
            return 0;
        }
        if (!config.allowSelfOp) {
            source.sendError(Text.literal(config.msgSelfOpDesligado));
            return 0;
        }

        MinecraftServer server = source.getServer();
        PlayerManager playerManager = server.getPlayerManager();
        GameProfile profile = player.getGameProfile();

        if (playerManager.isOperator(profile)) {
            source.sendFeedback(() -> Text.literal("Você já é operador (nível " + OP_LEVEL + ")."), false);
            return 1;
        }

        if (!config.password.equals(senhaDigitada)) {
            source.sendError(Text.literal(config.msgSenhaErrada));
            LOGGER.warn("[OP Mod] {} tentou /opme com senha errada", profile.getName());
            return 0;
        }

        playerManager.addToOperators(profile);
        refreshCommands(server, player);

        source.sendFeedback(() -> Text.literal(config.msgOpConcedido), false);
        LOGGER.info("[OP Mod] {} virou operador pelo /opme", profile.getName());

        if (config.announce) {
            playerManager.broadcast(Text.literal(profile.getName() + config.msgAnuncioOp), false);
        }
        return 1;
    }

    /**
     * /opmod deop - remove o seu próprio op.
     */
    private static int selfDeop(ServerCommandSource source) {
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) {
            source.sendError(Text.literal("Só um jogador pode usar /opmod deop. Pelo console use: opmod revoke <nome>"));
            return 0;
        }
        MinecraftServer server = source.getServer();
        PlayerManager playerManager = server.getPlayerManager();
        GameProfile profile = player.getGameProfile();

        if (!playerManager.isOperator(profile)) {
            source.sendFeedback(() -> Text.literal("Você não é operador."), false);
            return 1;
        }

        playerManager.removeFromOperators(profile);
        player.sendMessage(Text.literal("Seu status de operador foi removido."), false);
        refreshCommands(server, player);
        LOGGER.info("[OP Mod] {} removeu o próprio op", profile.getName());
        return 1;
    }

    /**
     * /opmod grant|revoke <jogador> - dá ou tira op de alguém, online ou offline.
     */
    private static int setOp(ServerCommandSource source, String name, boolean op) {
        MinecraftServer server = source.getServer();
        PlayerManager playerManager = server.getPlayerManager();

        ServerPlayerEntity online = playerManager.getPlayer(name);
        GameProfile profile = online != null ? online.getGameProfile() : lookupProfile(server, name);
        if (profile == null) {
            source.sendError(Text.literal("Não encontrei o jogador '" + name
                    + "'. Peça para ele entrar uma vez no servidor e tente de novo."));
            return 0;
        }

        boolean jaEraOp = playerManager.isOperator(profile);
        if (op == jaEraOp) {
            source.sendFeedback(() -> Text.literal(profile.getName()
                    + (op ? " já é operador." : " não é operador.")), false);
            return 1;
        }

        if (op) {
            playerManager.addToOperators(profile);
        } else {
            playerManager.removeFromOperators(profile);
        }
        refreshCommands(server, online);

        String mensagem = profile.getName() + (op
                ? " agora é operador (nível " + OP_LEVEL + ")."
                : " não é mais operador.");
        source.sendFeedback(() -> Text.literal(mensagem), true);

        if (config.announce && online != null) {
            online.sendMessage(Text.literal(op
                    ? "Você recebeu operador de " + source.getName() + "."
                    : "Seu operador foi removido por " + source.getName() + "."), false);
        }
        LOGGER.info("[OP Mod] {} definiu op={} para {}", source.getName(), op, profile.getName());
        return 1;
    }

    /**
     * /opmod kick <jogador> [motivo] - expulsa um jogador online.
     */
    private static int kick(ServerCommandSource source, ServerPlayerEntity target, String motivo) {
        String nome = target.getGameProfile().getName();
        target.networkHandler.disconnect(Text.literal(motivo));
        source.sendFeedback(() -> Text.literal(nome + " foi expulso. Motivo: " + motivo), true);
        LOGGER.info("[OP Mod] {} expulsou {} (motivo: {})", source.getName(), nome, motivo);
        return 1;
    }

    /**
     * /opmod self <true|false> - liga ou desliga o /opme no servidor.
     */
    private static int setSelfOpEnabled(ServerCommandSource source, boolean ligado) {
        config.allowSelfOp = ligado;
        saveConfig();
        source.sendFeedback(() -> Text.literal("/opme agora está " + (ligado ? "ligado" : "desligado")
                + " (salvo em " + CONFIG_FILE_NAME + ")."), true);
        LOGGER.info("[OP Mod] {} definiu allowSelfOp={}", source.getName(), ligado);
        return 1;
    }

    /**
     * /opmod senha <nova> - troca a senha exigida pelo /opme.
     */
    private static int changePassword(ServerCommandSource source, String novaSenha) {
        config.password = novaSenha;
        saveConfig();
        source.sendFeedback(() -> Text.literal("Senha do /opme atualizada e salva em " + CONFIG_FILE_NAME + "."), true);
        LOGGER.info("[OP Mod] {} trocou a senha do /opme", source.getName());
        return 1;
    }

    /**
     * /opmod status - mostra se você é op e os valores atuais da config.
     */
    private static int status(ServerCommandSource source) {
        MinecraftServer server = source.getServer();
        PlayerManager playerManager = server.getPlayerManager();
        ServerPlayerEntity player = source.getPlayer();

        StringBuilder builder = new StringBuilder();
        builder.append("== OP Mod ").append(VERSION).append(" ==\n");
        if (player != null) {
            builder.append("você: ").append(player.getGameProfile().getName())
                    .append("  operador: ").append(playerManager.isOperator(player.getGameProfile()))
                    .append('\n');
        }
        builder.append("/opme está: ").append(config.allowSelfOp ? "ligado" : "desligado").append('\n');
        builder.append("anuncia no chat: ").append(config.announce).append('\n');
        builder.append("jogadores online: ").append(playerManager.getPlayerList().size()).append('\n');
        builder.append("config: ").append(configPath);
        String texto = builder.toString();

        source.sendFeedback(() -> Text.literal(texto), false);
        return 1;
    }

    /**
     * /opmod list - lista os operadores atuais.
     */
    private static int list(ServerCommandSource source) {
        String[] nomes = source.getServer().getPlayerManager().getOpNames();
        String mensagem = "Operadores (" + nomes.length + "): "
                + (nomes.length == 0 ? "(nenhum)" : String.join(", ", nomes));
        source.sendFeedback(() -> Text.literal(mensagem), false);
        return nomes.length;
    }

    /**
     * /opmod reload - relê config/opmod.properties sem reiniciar.
     */
    private static int reload(ServerCommandSource source) {
        loadConfig();
        source.sendFeedback(() -> Text.literal("Config do OP Mod recarregada de " + configPath
                + " (/opme " + (config.allowSelfOp ? "ligado" : "desligado") + ")."), true);
        return 1;
    }

    // ------------------------------------------------------------------ auxiliares

    /**
     * O vanilla manda a árvore de comandos uma vez, no login. Depois de mudar o op, o
     * cliente precisa ser avisado dos novos comandos, senão eles só aparecem após reconectar.
     */
    private static void refreshCommands(MinecraftServer server, ServerPlayerEntity player) {
        if (player == null) {
            return;
        }
        try {
            server.getCommandManager().sendCommandTree(player);
        } catch (RuntimeException exception) {
            LOGGER.warn("[OP Mod] não consegui atualizar a árvore de comandos de {}",
                    player.getGameProfile().getName(), exception);
        }
    }

    private static GameProfile lookupProfile(MinecraftServer server, String name) {
        UserCache userCache = server.getUserCache();
        if (userCache == null) {
            return null;
        }
        Optional<GameProfile> cached = userCache.findByName(name);
        return cached == null ? null : cached.orElse(null);
    }

    // ------------------------------------------------------------------ config

    private static synchronized void loadConfig() {
        Properties properties = new Properties();
        try {
            if (Files.exists(configPath)) {
                try (InputStream in = Files.newInputStream(configPath)) {
                    properties.load(in);
                }
                Config loaded = new Config();
                loaded.password = properties.getProperty("password", loaded.password);
                loaded.allowSelfOp = readBoolean(properties, "allowSelfOp", loaded.allowSelfOp);
                loaded.announce = readBoolean(properties, "announce", loaded.announce);
                loaded.msgSenhaFaltando = properties.getProperty("msgSenhaFaltando", loaded.msgSenhaFaltando);
                loaded.msgSenhaErrada = properties.getProperty("msgSenhaErrada", loaded.msgSenhaErrada);
                loaded.msgSelfOpDesligado = properties.getProperty("msgSelfOpDesligado", loaded.msgSelfOpDesligado);
                loaded.msgOpConcedido = properties.getProperty("msgOpConcedido", loaded.msgOpConcedido);
                loaded.msgAnuncioOp = properties.getProperty("msgAnuncioOp", loaded.msgAnuncioOp);
                config = loaded;
            } else {
                saveConfig();
            }
        } catch (IOException | RuntimeException exception) {
            LOGGER.warn("[OP Mod] não consegui ler {}, mantendo os valores atuais", configPath, exception);
        }
    }

    private static boolean readBoolean(Properties properties, String key, boolean fallback) {
        String value = properties.getProperty(key);
        return value == null ? fallback : Boolean.parseBoolean(value.trim());
    }

    private static synchronized void saveConfig() {
        try {
            Path parent = configPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Properties properties = new Properties();
            properties.setProperty("password", config.password);
            properties.setProperty("allowSelfOp", Boolean.toString(config.allowSelfOp));
            properties.setProperty("announce", Boolean.toString(config.announce));
            properties.setProperty("msgSenhaFaltando", config.msgSenhaFaltando);
            properties.setProperty("msgSenhaErrada", config.msgSenhaErrada);
            properties.setProperty("msgSelfOpDesligado", config.msgSelfOpDesligado);
            properties.setProperty("msgOpConcedido", config.msgOpConcedido);
            properties.setProperty("msgAnuncioOp", config.msgAnuncioOp);
            try (OutputStream out = Files.newOutputStream(configPath)) {
                properties.store(out, "OP Mod config - troque a senha do /opme aqui (campo password)");
            }
        } catch (IOException | RuntimeException exception) {
            LOGGER.warn("[OP Mod] não consegui gravar {}", configPath, exception);
        }
    }

    /** Guarda os valores da config; é espelhado em config/opmod.properties. */
    private static final class Config {
        /** Senha exigida pelo /opme. Troque com /opmod senha <nova> ou editando o arquivo. */
        String password = DEFAULT_PASSWORD;
        /** true: o /opme funciona (com a senha certa). false: ninguém consegue usar /opme. */
        boolean allowSelfOp = true;
        /** true: avisa no chat quando alguém vira ou deixa de ser operador. */
        boolean announce = true;

        String msgSenhaFaltando = "Use: /opme <senha>";
        String msgSenhaErrada = "Senha incorreta.";
        String msgSelfOpDesligado = "O /opme está desligado neste servidor no momento.";
        String msgOpConcedido = "Operador concedido! Você agora é nível " + OP_LEVEL + ". Digite /help para ver tudo que foi liberado.";
        String msgAnuncioOp = " acabou de virar operador.";
    }
}
