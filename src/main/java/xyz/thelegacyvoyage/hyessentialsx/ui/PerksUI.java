package xyz.thelegacyvoyage.hyessentialsx.ui;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.List;
import java.util.Map;

import xyz.thelegacyvoyage.hyessentialsx.managers.PerkManager;

public final class PerksUI extends InteractiveCustomUIPage<PerksUI.Click> {
    private final PerkManager service;
    private final PlayerRef viewer;
    private final Map<String,Long> quotes=new java.util.HashMap<>();
    private boolean used;

    public PerksUI(PlayerRef p,PerkManager service) {
        super(p,CustomPageLifetime.CanDismiss,Click.CODEC);
        this.service=service;
        this.viewer=p;
    }
    public void build(Ref<EntityStore> ref,UICommandBuilder cmd,UIEventBuilder events,Store<EntityStore> store) {
        cmd.append("hyessentialsx/Perks.ui");
        cmd.set("#summary.Text",service.summary(viewer));
        for(String key:List.of("flight","speed","heal","repair","aqua","gold","green","pink","sunset","ocean","reset","stop")) {
            long quote=service.quote(viewer,key);
            if (quote<0) { cmd.set("#"+key+".Visible",false); continue; }
            quotes.put(key,quote);
            cmd.set("#"+key+".Text",service.label(viewer,key,quote));
            events.addEventBinding(CustomUIEventBindingType.Activating,"#"+key,EventData.of("Action",key),false);
        }
    }
    public synchronized void handleDataEvent(Ref<EntityStore> ref,Store<EntityStore> store,Click click) {
        if (used || ref==null || !ref.isValid() || viewer.getReference()!=ref || click.action==null || !quotes.containsKey(click.action)) return;
        used=true;
        close();
        if ("stop".equals(click.action)) service.stop(viewer);
        else service.purchase(viewer,click.action,quotes.get(click.action));
    }
    public static final class Click {
        public static final BuilderCodec<Click> CODEC=BuilderCodec.builder(Click.class,Click::new)
            .append(new KeyedCodec<>("Action",Codec.STRING),(d,v)->d.action=v,d->d.action).add().build();
        private String action;
    }
}
