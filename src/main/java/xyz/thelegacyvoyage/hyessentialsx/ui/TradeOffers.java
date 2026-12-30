package xyz.thelegacyvoyage.hyessentialsx.ui;

import com.google.gson.Gson;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopModel;
import java.util.*;

/** One page can settle at most one purchase before the server sends fresh buttons. */
final class TradeOffers {
    private static final Gson JSON=new Gson();
    private final Map<String,Offer> shown=new HashMap<>();
    private record Offer(String owner,int index,String trade) {}

    synchronized void reset() { shown.clear(); }

    synchronized String issue(ShopModel shop,int index) {
        String token=UUID.randomUUID().toString();
        shown.put(token,new Offer(shop.getOwnerUuid(),index,JSON.toJson(shop.getTrades().get(index))));
        return token;
    }

    synchronized int consume(ShopModel shop,String token) {
        var offer=shown.get(token);
        if (offer==null) return -1;
        shown.clear();
        if (!Objects.equals(offer.owner(),shop.getOwnerUuid()) || offer.index()>=shop.getTrades().size()) return -1;
        return offer.trade().equals(JSON.toJson(shop.getTrades().get(offer.index())))?offer.index():-1;
    }
}
