package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.command.system.ParseResult;
import com.hypixel.hytale.server.core.command.system.ParserContext;
import com.hypixel.hytale.server.core.command.system.Tokenizer;
import com.hypixel.hytale.server.core.console.ConsoleSender;
import xyz.thelegacyvoyage.hyessentialsx.models.PlayerDataModel;
import xyz.thelegacyvoyage.hyessentialsx.util.Log;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;

/** Checkpoint external effects individually. Never automatically repeat an indeterminate command. */
final class RewardDelivery {
    private RewardDelivery() {}

    static CompletableFuture<Void> dispatch(String raw) {
        String command = raw.strip();
        if (command.startsWith("/")) command = command.substring(1).strip();
        int space = command.indexOf(' ');
        String name = (space < 0 ? command : command.substring(0, space)).toLowerCase(Locale.ROOT);
        var manager = CommandManager.get();
        var handler = manager == null ? null : manager.resolveCommand(name);
        if (handler == null) throw new IllegalStateException("Unavailable reward command: " + name);
        // handleCommand also completes normally on parse errors. Inspect the native parse result.
        var result = new ParseResult();
        var tokens = Tokenizer.parseArguments(command, result);
        if (result.failed()) throw new IllegalArgumentException("Invalid command: " + name);
        var context = ParserContext.of(tokens, command, result);
        if (result.failed()) throw new IllegalArgumentException("Invalid arguments for " + name);
        var future = handler.acceptCall(ConsoleSender.INSTANCE, context, result);
        if (result.failed()) throw new IllegalArgumentException("Rejected command: " + name);
        return future == null ? CompletableFuture.completedFuture(null) : future;
    }

    static CompletableFuture<Void> run(StorageManager storage, UUID id, String key,
                                       List<String> commands, long cost, Consumer<PlayerDataModel> complete,
                                       Function<String, CompletableFuture<Void>> dispatch) {
        if (!storage.isPlayerDataAvailable(id)) return CompletableFuture.failedFuture(
                new IllegalStateException("Player record unavailable"));
        PlayerDataModel data = storage.getPlayerData(id);
        int start;
        synchronized (data) {
            synchronized (storage) {
                Integer progress = data.getRewardProgress().get(key);
                if (progress != null && progress < 0) return null;
                if (cost < 0 || data.getBalance() < cost) return CompletableFuture.failedFuture(
                        new IllegalStateException("Insufficient funds"));
                data.setBalance(data.getBalance() - cost);
                int next = progress == null ? 0 : progress;
                start = next;
                if (next > commands.size()) {
                    data.setBalance(data.getBalance() + cost);
                    return CompletableFuture.failedFuture(new IllegalStateException("Reward definition changed"));
                }
                data.getRewardProgress().put(key, -next - 1);
                if (!storage.commitPlayers(Map.of(id, data))) {
                    if (progress == null) data.getRewardProgress().remove(key);
                    else data.getRewardProgress().put(key, progress);
                    data.setBalance(data.getBalance() + cost);
                    return CompletableFuture.failedFuture(new IllegalStateException("Could not record reward intent"));
                }
            }
        }
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (int i = start; i < commands.size(); i++) {
            int step = i;
            chain = chain.thenCompose(ignored -> dispatch.apply(commands.get(step))).thenRun(() -> {
                if (step + 1 == commands.size()) return;
                synchronized (data) {
                    synchronized (storage) {
                        data.getRewardProgress().put(key, -step - 2);
                        if (!storage.commitPlayers(Map.of(id, data))) throw new IllegalStateException("Checkpoint failed");
                    }
                }
            });
        }
        return chain.whenComplete((ignored, error) -> {
            synchronized (data) {
                synchronized (storage) {
                    if (error == null) {
                        complete.accept(data);
                        data.getRewardProgress().remove(key);
                    } else {
                        int failed = -data.getRewardProgress().get(key) - 1;
                        if (cost > Long.MAX_VALUE - data.getBalance()) {
                            Log.error("Manual refund required for " + id + " reward " + key + " amount " + cost);
                            return;
                        }
                        data.setBalance(data.getBalance() + cost);
                        data.getRewardProgress().put(key, failed);
                        Log.warn("Reward " + key + " stopped at command " + (failed + 1) + " for " + id + ": " + error);
                    }
                    if (!storage.commitPlayers(Map.of(id, data))) {
                        Log.error("Reward settlement requires review for " + id + " / " + key);
                        throw new IllegalStateException("Reward settlement failed");
                    }
                }
            }
        });
    }
}
