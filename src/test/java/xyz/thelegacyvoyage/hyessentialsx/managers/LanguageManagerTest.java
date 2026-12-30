package xyz.thelegacyvoyage.hyessentialsx.managers;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import xyz.thelegacyvoyage.hyessentialsx.storage.JsonStorageBackend;
import xyz.thelegacyvoyage.hyessentialsx.util.ConfigManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class LanguageManagerTest {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[^{}]+}");
    private static final Path BUNDLES = Path.of("src/main/resources/lang");

    @Test
    void bundledMessagesMatchEnglishKeysAndPlaceholderCounts() throws IOException {
        JsonObject english = read(BUNDLES.resolve("en-us.json"));
        try (var files = Files.list(BUNDLES)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".json")).toList()) {
                JsonObject bundle = read(file);
                assertEquals(english.keySet(), bundle.keySet(), file.toString());
                for (String key : english.keySet()) {
                    String message = bundle.get(key).getAsString();
                    String context = file.getFileName() + " / " + key;
                    assertFalse(message.isBlank(), context);
                    assertEquals(placeholders(english.get(key).getAsString()), placeholders(message), context);
                }
            }
        }
    }

    @Test
    void freshInstallUsesBundledTranslationsAndFallsBackToEnglish(@TempDir Path folder) throws IOException {
        StorageManager storage = new StorageManager(new JsonStorageBackend(folder));
        try {
            LanguageManager languages = new LanguageManager(folder, new ConfigManager(folder), storage);
            for (String language : languages.getAvailableLanguages()) {
                String filename = language + ".json";
                assertEquals(read(BUNDLES.resolve(filename)), read(folder.resolve("lang").resolve(filename)), language);
            }
            assertEquals("Unknown", languages.translate("missing", "info.unknown", Map.of()));
            assertEquals("Unbekannt", languages.translate("de-de", "info.unknown", Map.of()));
            assertEquals("&c/test: Deaktiviert",
                    languages.translate("de-de", "command.disabled", Map.of("command", "/test")));
            assertEquals("&c/test is disabled.",
                    languages.translate("missing", "command.disabled", Map.of("command", "/test")));
            assertEquals("unknown.key", languages.translate("de-de", "unknown.key", Map.of()));
        } finally {
            storage.shutdown();
        }
    }

    private static JsonObject read(Path file) throws IOException {
        return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
    }

    private static List<String> placeholders(String message) {
        return PLACEHOLDER.matcher(message).results().map(MatchResult::group).sorted().toList();
    }
}
