package xyz.thelegacyvoyage.hyessentialsx.commands.plugin;

import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractAsyncCommand;
import xyz.thelegacyvoyage.hyessentialsx.managers.SpawnManager;
import xyz.thelegacyvoyage.hyessentialsx.managers.StorageManager;
import xyz.thelegacyvoyage.hyessentialsx.migration.MigrationManager;
import xyz.thelegacyvoyage.hyessentialsx.migration.ModMigration;
import xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil;
import xyz.thelegacyvoyage.hyessentialsx.util.Messages;

import javax.annotation.Nonnull;
import java.io.File;
import xyz.thelegacyvoyage.hyessentialsx.util.Log;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class MigrateSubCommand extends AbstractAsyncCommand {

    private static final String PERMISSION_NODE = "hyessentialsx.migrate";
    private static final DateTimeFormatter BACKUP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private int ipDays() {
        return xyz.thelegacyvoyage.hyessentialsx.HyEssentialsXPlugin.getInstance().getConfigManager().migrationIpDays();
    }

    private final StorageManager storage;
    private final MigrationManager migrationManager;
    private final Path dataFolder;
    private final RequiredArg<String> modArg;

    public MigrateSubCommand(@Nonnull StorageManager storage,
                             @Nonnull SpawnManager spawnManager,
                             @Nonnull Path dataFolder) {
        super("migrate", "Migrate data from other mods");
        this.storage=storage;
        this.migrationManager = new MigrationManager(storage, spawnManager, dataFolder);
        this.dataFolder = dataFolder;
        this.setPermissionGroups();
        CommandPermissionUtil.apply(this, PERMISSION_NODE);
        this.modArg = withRequiredArg("mod", "Mod to migrate from", ArgTypes.STRING);
        this.addUsageVariant(new MigrateMergeCommand());
        this.addSubCommand(new Preview());
    }

    @Override
    protected CompletableFuture<Void> executeAsync(@Nonnull CommandContext context) {
        if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
            Messages.noPerm(context, "/hyessentialsx migrate");
            return CompletableFuture.completedFuture(null);
        }

        String modName = context.get(modArg);
        MigrationManager.ModType mod = MigrationManager.ModType.fromName(modName);
        if (mod == null) {
            Messages.errKey(context, "migrate.invalid_mod", java.util.Map.of(
                    "mods", MigrationManager.ModType.supportedNames()
            ));
            return CompletableFuture.completedFuture(null);
        }

        return runMigration(context, mod, true);
    }

    private CompletableFuture<Void> runMigration(@Nonnull CommandContext context,
                                                 @Nonnull MigrationManager.ModType mod,
                                                 boolean merge) {
        Path sourceDir = migrationManager.resolveSourceDir(mod);
        if (!Files.exists(sourceDir) || !Files.isDirectory(sourceDir)) {
            Messages.errKey(context, "migrate.source_missing", java.util.Map.of(
                    "path", sourceDir.toAbsolutePath().toString()
            ));
            return CompletableFuture.completedFuture(null);
        }

        Messages.warnKey(context, "migrate.start", java.util.Map.of("mod", mod.getDisplayName()));
        Messages.send(context, Messages.tr(null, "migrate.source", java.util.Map.of(
                "path", sourceDir.toAbsolutePath().toString()
        )));
        String mergeState = Messages.tr(null,
                merge ? "migrate.merge.enabled" : "migrate.merge.disabled",
                java.util.Map.of());
        Messages.send(context, Messages.tr(null, "migrate.merge", java.util.Map.of(
                "state", mergeState
        )));

        Messages.warnKey(context, "migrate.backup.start", java.util.Map.of());
        storage.flush();
        Path backup = createBackup();
        if (backup != null) {
            Messages.okKey(context, "migrate.backup.created", java.util.Map.of(
                    "file", backup.getFileName().toString()
            ));
        } else {
            Messages.warnKey(context, "migrate.backup.failed", java.util.Map.of());
            return CompletableFuture.completedFuture(null);
        }

        ModMigration.MigrationResult result = migrationManager.migrate(mod,merge,false,ipDays());
        if (result.isSuccess()) {
            Messages.okKey(context, "migrate.success", java.util.Map.of());
            Messages.send(context, Messages.tr(null, "migrate.summary", java.util.Map.of(
                    "summary", result.getSummary()
            )));
            for (String notice : result.getNotices()) {
                Messages.warn(context, notice);
            }
            if (backup != null) {
                Messages.send(context, Messages.tr(null, "migrate.backup.saved", java.util.Map.of(
                        "path", backup.toAbsolutePath().toString()
                )));
            }
            Messages.warnKey(context, "migrate.restart", java.util.Map.of());
        } else {
            Messages.errKey(context, "migrate.failed", java.util.Map.of(
                    "error", result.getErrorMessage()
            ));
            if (backup != null) {
                Messages.warnKey(context, "migrate.backup.restore", java.util.Map.of(
                        "path", backup.toAbsolutePath().toString()
                ));
            }
        }

        return CompletableFuture.completedFuture(null);
    }

    private final class Preview extends AbstractAsyncCommand {
        private final RequiredArg<String> source;
        Preview() {
            super("preview","Preview a merge without saving changes");
            source=withRequiredArg("mod","Source mod",ArgTypes.STRING);
            CommandPermissionUtil.apply(this,PERMISSION_NODE);
        }
        @Override protected CompletableFuture<Void> executeAsync(CommandContext ctx) {
            if (!CommandPermissionUtil.hasPermission(ctx.sender(),PERMISSION_NODE)) {
                Messages.noPerm(ctx,"/hex migrate preview"); return CompletableFuture.completedFuture(null);
            }
            var mod=MigrationManager.ModType.fromName(ctx.get(source));
            if (mod==null) Messages.errKey(ctx,"migrate.invalid_mod",java.util.Map.of("mods",MigrationManager.ModType.supportedNames()));
            else {
                var result=migrationManager.migrate(mod,true,true,ipDays());
                if (result.isSuccess()) Messages.send(ctx,result.getSummary());
                else Messages.errKey(ctx,"migrate.failed",java.util.Map.of("error",String.valueOf(result.getErrorMessage())));
                result.getNotices().forEach(n -> Messages.warn(ctx,n));
            }
            return CompletableFuture.completedFuture(null);
        }
    }

    private final class MigrateMergeCommand extends AbstractAsyncCommand {
        private final RequiredArg<String> modArg;
        private final RequiredArg<Boolean> mergeArg;

        private MigrateMergeCommand() {
            super("Migrate data from other mods with merge mode");
            this.modArg = withRequiredArg("mod", "Mod to migrate from", ArgTypes.STRING);
            this.mergeArg = withRequiredArg("merge", "Merge with existing data", ArgTypes.BOOLEAN);
        }

        {
            requireNoPermission();
        }

        @Override
        protected CompletableFuture<Void> executeAsync(@Nonnull CommandContext context) {
            if (!xyz.thelegacyvoyage.hyessentialsx.util.CommandPermissionUtil.hasPermission(context.sender(), PERMISSION_NODE)) {
                Messages.noPerm(context, "/hyessentialsx migrate");
                return CompletableFuture.completedFuture(null);
            }

            String modName = context.get(modArg);
            MigrationManager.ModType mod = MigrationManager.ModType.fromName(modName);
            if (mod == null) {
                Messages.errKey(context, "migrate.invalid_mod", java.util.Map.of(
                        "mods", MigrationManager.ModType.supportedNames()
                ));
                return CompletableFuture.completedFuture(null);
            }
            Boolean merge = context.get(mergeArg);
            return runMigration(context, mod, merge == null || merge);
        }
    }

    private Path createBackup() {
        try {
            Path parent = dataFolder.getParent() != null ? dataFolder.getParent() : dataFolder;
            Path backupDir = parent.resolve("HyEssentialsX-Backups");
            Files.createDirectories(backupDir);
            String timestamp = LocalDateTime.now().format(BACKUP_FORMAT);
            Path backupFile = backupDir.resolve("HyEssentialsX-Backup_" + timestamp + "-" + java.util.UUID.randomUUID() + ".zip");
            Path partial = Files.createTempFile(backupDir,"migration-", ".partial");
            try {
                Path snapshot = Files.createTempFile(backupDir,"snapshot-", ".db");
                try {
                    storage.requireMigrationStorage();
                    Path database = storage.snapshotSqlite(dataFolder,snapshot);
                    try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(partial))) {
                        zipDirectory(dataFolder.toFile(), "HyEssentialsX", zos, database);
                        if (database != null) {
                            Path relative = dataFolder.toAbsolutePath().normalize().relativize(database);
                            zos.putNextEntry(new ZipEntry("HyEssentialsX/" + relative.toString().replace(File.separatorChar,'/')));
                            Files.copy(snapshot,zos);
                            zos.closeEntry();
                        }
                    }
                } finally {
                    Files.deleteIfExists(snapshot);
                }
                return Files.move(partial,backupFile);
            } finally {
                Files.deleteIfExists(partial);
            }
        } catch (Exception e) {
            Log.error("Migration backup failed",e);
            return null;
        }
    }

    private void zipDirectory(File dir, String baseName, ZipOutputStream zos, Path database) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) throw new IOException("Cannot read backup source");
        for (File file : files) {
            Path path = file.toPath().toAbsolutePath().normalize();
            if (Files.isSymbolicLink(path)) throw new IOException("Linked file in backup source");
            if (database != null && (database.equals(path) || path.equals(Path.of(database+"-wal"))
                    || path.equals(Path.of(database+"-shm")) || path.equals(Path.of(database+"-journal")))) continue;
            if (file.isDirectory()) {
                zipDirectory(file, baseName + "/" + file.getName(), zos, database);
                continue;
            }
            zos.putNextEntry(new ZipEntry(baseName + "/" + file.getName()));
            Files.copy(path,zos);
            zos.closeEntry();
        }
    }
}
