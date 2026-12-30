package xyz.thelegacyvoyage.hyessentialsx.migration;

import com.google.gson.*;
import org.tomlj.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import xyz.thelegacyvoyage.hyessentialsx.models.*;

final class KitImport {
    private KitImport() {}

    static List<KitModel> read(Path directory, MigrationManager.ModType mod, List<String> notices) throws IOException {
        Map<String,KitModel> result=new LinkedHashMap<>();
        if (mod==MigrationManager.ModType.ESSENTIALS_CORE) {
            Path path=directory.resolve("kits.toml");
            if (!Files.isRegularFile(path)) return List.of();
            var parsed=Toml.parse(path);
            if (parsed.hasErrors()) throw new IOException("Invalid kits.toml: "+parsed.errors().getFirst());
            var table=parsed.getTable("kits");
            if (table==null) throw new IOException("Missing [kits] in kits.toml");
            for (String name:table.keySet()) {
                var kit=table.getTable(List.of(name));
                if (kit!=null) add(result,name,JsonParser.parseString(kit.toJson()).getAsJsonObject(),notices);
            }
        } else if (mod==MigrationManager.ModType.ESSENTIALS_PLUS || mod==MigrationManager.ModType.ELITE_ESSENTIALS) {
            Path path=directory.resolve("kits.json");
            if (!Files.isRegularFile(path)) return List.of();
            var raw=JsonParser.parseString(Files.readString(path));
            if (raw.isJsonObject() && raw.getAsJsonObject().has("kits")) raw=raw.getAsJsonObject().get("kits");
            if (raw.isJsonArray()) {
                for (var element:raw.getAsJsonArray()) {
                    if (!element.isJsonObject()) { notices.add("Skipped non-object kit"); continue; }
                    var kit=element.getAsJsonObject();
                    add(result,text(kit,"id","name","kitName"),kit,notices);
                }
            } else {
                if (!raw.isJsonObject()) throw new IOException("Expected a kit list or map");
                for (var entry:raw.getAsJsonObject().entrySet()) {
                    if (!entry.getValue().isJsonObject()) {
                        notices.add("Skipped unsupported kit: "+entry.getKey());
                        continue;
                    }
                    add(result,entry.getKey(),entry.getValue().getAsJsonObject(),notices);
                }
            }
        }
        return List.copyOf(result.values());
    }

    private static String text(JsonObject obj, String... keys) {
        for (String key:keys) if (obj.has(key) && obj.get(key).isJsonPrimitive()) return obj.get(key).getAsString();
        return "";
    }
    private static int number(JsonObject obj,int fallback,String... keys) {
        var value=text(obj,keys);
        return value.isBlank()?fallback:Integer.parseInt(value);
    }
    private static void add(Map<String,KitModel> result,String name,JsonObject kit,List<String> notices) {
        try {
            if (!name.matches("[A-Za-z0-9_-]{1,64}") || !kit.has("items") || !kit.get("items").isJsonArray())
                throw new IllegalArgumentException();
            List<KitItemModel> items=new ArrayList<>();
            for (var element:kit.getAsJsonArray("items")) {
                var item=element.getAsJsonObject();
                String id=text(item,"item-id","itemId","id","item");
                int qty=number(item,1,"quantity","amount","count");
                int slot=number(item,-1,"slot");
                if (id.isBlank() || qty<1 || qty>10000 || slot< -1 || slot>Short.MAX_VALUE) throw new IllegalArgumentException();
                var model=new KitItemModel((short)slot,id,qty,0,0,null);
                model.setSection(text(item,"section"));
                items.add(model);
            }
            if (items.isEmpty()) throw new IllegalArgumentException();
            int cooldown=number(kit,0,"cooldownSeconds","cooldown");
            int limit=Boolean.parseBoolean(text(kit,"oneTime","onetime"))?1:number(kit,0,"maxUses");
            if (cooldown<0 || limit<0) throw new IllegalArgumentException();
            var model=new KitModel(name,cooldown,limit,items);
            if ("replace".equalsIgnoreCase(text(kit,"type")))
                notices.add(name+": imported as additive to preserve inventories.");
            if (kit.has("commands") || kit.has("permission") || kit.has("display-name"))
                notices.add(name+": review permissions, display name and actions separately.");
            if (result.putIfAbsent(name.toLowerCase(Locale.ROOT),model)!=null) notices.add("Duplicate kit "+name);
        } catch (RuntimeException ex) {
            notices.add("Skipped unsupported kit: "+name);
        }
    }
}
