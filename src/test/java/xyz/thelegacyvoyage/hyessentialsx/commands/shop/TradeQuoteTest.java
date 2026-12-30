package xyz.thelegacyvoyage.hyessentialsx.commands.shop;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TradeQuoteTest {
    @Test void malformedConfirmationCannotChangeRequestedQuantity() {
        assertEquals(4,QuickTradeCommand.parseCount("buy shop wood 4 confirm".split(" "),true,false,false));
        assertEquals(-1,QuickTradeCommand.parseCount("buy shop wood 4 5 confirm".split(" "),true,false,false));
        assertEquals(-1,QuickTradeCommand.parseCount("sell shop preview confirm".split(" "),false,false,false));
        assertEquals(-1,QuickTradeCommand.parseCount("sellall shop 1 confirm".split(" "),false,true,false));
        assertEquals(1,QuickTradeCommand.parseCount("sellall shop confirm".split(" "),false,true,false));
    }

    @Test void confirmationRequiresSameShopPriceScaleInventoryAndDeadline() {
        var lines=List.of(new QuickTradeCommand.Line(1,"wood",5,10,20));
        var quote=new QuickTradeCommand.Quote("general",2,lines,100);
        assertTrue(quote.matches("general",2,lines,99));
        assertFalse(quote.matches("general",2,lines,100));
        assertFalse(quote.matches("other",2,lines,1));
        assertFalse(quote.matches("general",0,lines,1));
        assertFalse(quote.matches("general",2,List.of(new QuickTradeCommand.Line(1,"wood",5,10,21)),1));
        assertFalse(quote.matches("general",2,List.of(new QuickTradeCommand.Line(1,"wood",6,10,20)),1));
    }
}
