package cn.hotcoco.market;

import cn.hotcoco.api.ui.HotcocoUi;
import cn.hotcoco.economy.api.Economy;

/** 业务组件只依赖各自用到的服务。菜单通过此入口导航。 */
final class Market {
    final HotcocoMarket plugin;
    final HotcocoUi ui;
    final MarketDb db;
    final Economy economy;
    final Payments payments;
    final Listings listings;
    final Shops shops;
    final Catalog catalog;
    final InventoryBridge inventory;
    final BrowseMenus browse;
    final TradeMenus trade;
    final ListingMenu editor;
    final AuctionMenu auction;
    final MarketSkin skin;
    final MarketWindows windows;
    final MarketInput input;
    final PersonalMenus personal;

    Market(HotcocoMarket plugin, HotcocoUi ui, MarketDb db, Economy economy) {
        this.plugin = plugin;
        this.ui = ui;
        this.db = db;
        this.economy = economy;
        payments = new Payments(db, economy, plugin::alert, plugin::report);
        listings = new Listings(db, payments);
        shops = new Shops(db, payments);
        catalog = new Catalog(db);
        inventory = new InventoryBridge(plugin, listings);
        browse = new BrowseMenus(this);
        trade = new TradeMenus(this);
        input = new MarketInput(plugin);
        skin = new MarketSkin(plugin);
        windows = new MarketWindows(plugin, skin);
        editor = new ListingMenu(this);
        auction = new AuctionMenu(this);
        personal = new PersonalMenus(this);
    }
}
