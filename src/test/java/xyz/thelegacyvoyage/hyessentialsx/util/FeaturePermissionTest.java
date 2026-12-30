package xyz.thelegacyvoyage.hyessentialsx.util;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class FeaturePermissionTest {
    @Test void publicPrefixesCannotAuthorizeStaffFeaturesOrBypasses() {
        for (String key:List.of("kit.loadout","kit.give","kit.all","kit.bypass","kit.starter.bypass",
                "clearchat.all","clearchat.other","warp.other","warp.bypass","warpinfo.coordinates","spy.channels","event.admin","case.notes",
                "modules.edit","groups","policy","maintenance","tppos","tpall","afk.kick.bypass","ignore.inspect")) {
            String node="hyessentialsx."+key;
            assertTrue(CommandPermissionUtil.isAdminPermission(node) || !CommandPermissionUtil.isPlayerPermission(node),node);
        }
        for (String key:List.of("kit.starter","clearchat.self","warp.hub","recover","prefs","orders","staff","helpop","event","pay")) {
            String node="hyessentialsx."+key;
            assertTrue(CommandPermissionUtil.isPlayerPermission(node) && !CommandPermissionUtil.isAdminPermission(node),node);
        }
    }
}
