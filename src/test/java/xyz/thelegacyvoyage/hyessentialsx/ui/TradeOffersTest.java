package xyz.thelegacyvoyage.hyessentialsx.ui;

import org.junit.jupiter.api.Test;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopModel;
import xyz.thelegacyvoyage.hyessentialsx.models.ShopTradeModel;
import static org.junit.jupiter.api.Assertions.*;

class TradeOffersTest {
    @Test void repeatedStaleAndRepricedButtonsCannotSettle() {
        var shop=new ShopModel();
        var item=new ShopTradeModel("wood");
        shop.getTrades().add(item);
        var offers=new TradeOffers();
        var one=offers.issue(shop,0);
        var ten=offers.issue(shop,0);
        assertEquals(0,offers.consume(shop,one));
        assertEquals(-1,offers.consume(shop,one));
        assertEquals(-1,offers.consume(shop,ten));
        var stale=offers.issue(shop,0);
        item.setMoneyCost(99);
        assertEquals(-1,offers.consume(shop,stale));
        var closed=offers.issue(shop,0);
        offers.reset();
        assertEquals(-1,offers.consume(shop,closed));
    }
}
