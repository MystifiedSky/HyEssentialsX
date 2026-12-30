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



public final class SettingsUI extends InteractiveCustomUIPage<SettingsUI.Click> {
    private final Map<String,String> options;
    private final java.util.function.Consumer<String> select;
    private boolean used;

    public SettingsUI(PlayerRef player, Map<String,String> options,java.util.function.Consumer<String> select) {
        super(player,CustomPageLifetime.CanDismiss,Click.CODEC);
        this.options=new java.util.LinkedHashMap<>(options);
        this.select=select;
    }
    @Override public void build(Ref<EntityStore> ref,UICommandBuilder cmd,UIEventBuilder events,Store<EntityStore> store) {
        cmd.append("hyessentialsx/Settings.ui");
        int index=0;
        for (var e:options.entrySet()) {
            String selector="#choice"+index++;
            cmd.set(selector+".Text",e.getValue());
            events.addEventBinding(CustomUIEventBindingType.Activating,selector,EventData.of("Action",e.getKey()),false);
        }
        while(index<11) cmd.set("#choice"+(index++)+".Visible",false);
    }
    @Override public synchronized void handleDataEvent(Ref<EntityStore> ref,Store<EntityStore> store,Click click) {
        if (used || ref==null || !ref.isValid() || click.action==null || !options.containsKey(click.action)) return;
        used=true;
        close();
        select.accept(click.action);
    }
    public static final class Click {
        public static final BuilderCodec<Click> CODEC=BuilderCodec.builder(Click.class,Click::new)
            .append(new KeyedCodec<>("Action",Codec.STRING),(d,v)->d.action=v,d->d.action).add().build();
        private String action;
    }
}
