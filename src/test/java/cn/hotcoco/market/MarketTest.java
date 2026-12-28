package cn.hotcoco.market;

import cn.hotcoco.economy.api.Economy;
import cn.hotcoco.economy.api.Order;
import cn.hotcoco.economy.api.Receipt;
import cn.hotcoco.economy.api.Currency;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.nio.file.Files;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static cn.hotcoco.market.Model.*;
import static cn.hotcoco.market.Catalog.*;
import static org.junit.jupiter.api.Assertions.*;

final class MarketTest {
    @TempDir Path temp;
    private final User seller = user("Alice"), buyer = user("Bob"), other = user("CoCo");
    private final Currency coin = new Currency("coin", "金币", 2, 10000, 100000000000L, true, 1, 100000000, true, true);
    private final Map<UUID, Long> balances = new ConcurrentHashMap<>();
    private final Map<UUID, Receipt> receipts = new ConcurrentHashMap<>();
    private final AtomicBoolean loseNextReceipt = new AtomicBoolean();
    private final List<Throwable> failures = new CopyOnWriteArrayList<>();
    private YamlConfiguration config;
    private TestDatabase sql;
    private Rules rules;
    private MarketDb db;
    private Catalog catalog;
    private Listings listings;
    private Shops shops;
    private Payments payments;
    private Instant time = Instant.parse("2026-12-01T12:00:00Z");

    private static User user(String name) { return new User(UUID.randomUUID(), name); }
    private long balance(User player) { return balances.getOrDefault(player.id(), coin.initial()); }
    private synchronized CompletableFuture<Receipt> post(Order order) {
        var result = receipts.computeIfAbsent(order.id(), ignored -> {
            var key = order.account().playerId();
            long before = balances.getOrDefault(key, coin.initial());
            long value = before + (order.kind() == Order.Kind.DEPOSIT ? order.amount() : -order.amount());
            var status = value < 0       ? Receipt.Status.INSUFFICIENT
                : value > coin.maximum() ? Receipt.Status.OVER_LIMIT
                                         : Receipt.Status.SUCCESS;
            if (status == Receipt.Status.SUCCESS) balances.put(key, value);
            return new Receipt(order, status, before, value, 0, 0, false);
        });
        assertEquals(order, result.order());
        if (loseNextReceipt.getAndSet(false)) return CompletableFuture.failedFuture(new TimeoutException());
        return CompletableFuture.completedFuture(result);
    }

    @BeforeEach
    void setup() throws Exception {
        config = new YamlConfiguration();
        config.load(new File("src/main/resources/config.yml"));
        rules = load();
        sql = new TestDatabase(temp.resolve("market.db").toString());
        restart();
    }

    private Rules load() { return Rules.load(config, Map.of(coin.id(), coin)); }

    @Test
    void switchingSaleModeKeepsSearchCategorySellerAndSort() {
        Shop shop = open();
        Lot fixed = list(seller, false);
        Lot auction = list(seller, true);
        list(other, false);
        var source = Query.of(View.MARKET).bySeller(seller).search("钻石").choose(Category.MINERAL).order(1, false);
        var bids = source.window(112).saleMode(View.AUCTIONS);
        assertEquals(source, bids.saleMode(View.MARKET));
        assertEquals(List.of(auction), catalog.browse(buyer, bids).join().rows().items());
        var sale = bids.saleMode(View.FIXED);
        assertEquals(List.of(fixed), catalog.browse(buyer, sale).join().rows().items());
        assertEquals(Query.of(View.FIXED).bySeller(seller).search("钻石").order(1, false), sale.clearFilters());
    }

    @Test
    void personalFiltersStayPrivateAndShowAvailableCategoryCounts() {
        list(seller, false);
        list(other, false);
        for (var view : List.of(View.MINE, View.BIDS, View.PICKUP, View.SOLD, View.BOUGHT)) {
            var q = Query.of(view).search("钻石").order(1, false).choose(Category.BLOCK);
            assertThrows(IllegalArgumentException.class, () -> q.saleMode(View.FIXED));
            assertEquals(Query.of(view).search("钻石").order(1, false), q.clearFilters());
            var result = catalog.browse(seller, q).join();
            assertEquals(view == View.MINE ? 1 : 0, result.rows().total());
            assertEquals(view == View.MINE ? 1 : 0, result.counts().count(Category.MINERAL));
        }
    }

    @Test
    void pickupRemindersRemainButShopInvitationsStayHidden() {
        shops.invite(seller, open(), buyer).join();
        listings.purchase(buyer, list(other, false), 1000).join();
        assertEquals(1, catalog.waiting(buyer).join());
        for (var view : List.of(View.MARKET, View.AUCTIONS, View.FIXED)) {
            var page = catalog.browse(buyer, Query.of(view)).join();
            assertEquals(1, page.pickups());
            assertEquals(1, shops.invitations(buyer).join().size());
        }
        assertEquals(0, catalog.waiting(other).join());
    }

    private void restart() {
        var economy = (Economy) Proxy.newProxyInstance(
            Economy.class.getClassLoader(), new Class[] {Economy.class}, (self, method, args) -> {
                if (!method.getName().equals("post")) throw new AssertionError(method);
                return post((Order) args[0]);
            });
        db = new MarketDb(sql, rules, new Clock() {
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }
            public Clock withZone(ZoneId zone) {
                return this;
            }
            public Instant instant() {
                return time;
            }
        });
        db.initialize().join();
        payments = new Payments(db, economy, alert -> {}, failures::add);
        listings = new Listings(db, payments);
        shops = new Shops(db, payments);
        catalog = new Catalog(db);
    }

    private Draft draft(User user, boolean auction) {
        var quote = catalog.quote(user).join();
        var goods = new Goods("DIAMOND", "钻石", "diamond 钻石", Category.MINERAL, 3, new byte[] {7, 6, 5});
        return new Draft(user, null, goods, 1000, auction ? rules.minutes() : 0,
            quote.rate(), quote.rules());
    }
    private Lot list(User user, boolean auction) {
        var id = listings.stage(draft(user, auction)).join();
        listings.staged(id, true).join();
        return lot(id);
    }
    private Lot lot(long id) { return sql.transaction(tx -> byId(db, tx, id)).join(); }
    private List<Lot> rows(User user, View view) { return catalog.browse(user, Query.of(view)).join().rows().items(); }
    private Shop open() {
        shops.name(seller, null, "可可小铺", "出售钻石", rules).join();
        return shops.team(seller).join().shop();
    }
    private void denied(CompletableFuture<?> result) {
        var error = assertThrows(CompletionException.class, result::join);
        assertInstanceOf(MarketException.class, error.getCause(), error::toString);
    }

    @Test
    void taxPrecisionAndLimits() {
        assertEquals(5, Rules.Tax.fee(101, 500));
        assertEquals(0, Rules.Tax.fee(1, 9999));
        assertEquals(Long.MAX_VALUE / 2, Rules.Tax.fee(Long.MAX_VALUE, 5000));
        assertThrows(MarketException.class, () -> rules.parse("1e3"));
        assertThrows(MarketException.class, () -> rules.parse("0.001"));
        assertThrows(MarketException.class, () -> rules.parse("0"));
        config.set("shop.partners", 6);
        assertThrows(MarketException.class, this::load);
        config.set("shop.partners", 5);
        config.set("tax.mode", "nonsense");
        assertThrows(MarketException.class, this::load);
    }

    @Test
    void singleSaleMoneyOwnershipAndPickup() {
        Lot sold = list(seller, false);
        denied(listings.purchase(seller, sold, 1000));
        denied(listings.price(other, sold, 100));
        denied(listings.purchase(buyer, sold, 999));
        listings.purchase(buyer, sold, 1000).join();
        assertEquals(9000, balance(buyer));
        assertEquals(10850, balance(seller));
        assertEquals(1000, catalog.account(buyer).join().spent());
        assertEquals(950, catalog.account(seller).join().income());
        assertEquals(1, rows(buyer, View.BOUGHT).size());
        assertTrue(rows(other, View.PICKUP).isEmpty());
        var item = rows(buyer, View.PICKUP).getFirst();
        denied(listings.reserve(other, item));
        ItemMove reserved = listings.reserve(buyer, item).join();
        assertArrayEquals(new byte[] {7, 6, 5}, reserved.data());
        denied(listings.reserve(buyer, item));
        listings.delivered(reserved, false).join();
        var fresh = listings.reserve(buyer, lot(item.id())).join();
        denied(listings.delivered(reserved, true));
        listings.delivered(fresh, true).join();
        assertTrue(rows(buyer, View.PICKUP).isEmpty());
        assertEquals(State.TAKEN, lot(item.id()).state());
        assertTrue(failures.isEmpty());
    }

    @Test
    void simultaneousBuyersOnlyOnePays() throws Exception {
        var goods = list(seller, false);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var requests = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 16; i++) {
                User candidate = user("bidder" + i);
                requests.add(pool.submit(() -> {
                    try {
                        listings.purchase(candidate, goods, 1000).join();
                        return true;
                    } catch (CompletionException ex) {
                        assertInstanceOf(MarketException.class, ex.getCause());
                        return false;
                    }
                }));
            }
            int winners = 0;
            for (var request : requests)
                if (request.get()) winners++;
            assertEquals(1, winners);
        }
        assertEquals(3, receipts.size());
        assertEquals(10850, balance(seller));
    }

    @Test
    void auctionRefundReserveAndCloseAfterRestart() {
        var first = list(seller, true);
        listings.purchase(buyer, first, 1100).join();
        var current = lot(first.id());
        denied(listings.purchase(other, first, 1400));
        denied(listings.purchase(other, current, 1099));
        denied(listings.price(seller, current, 700));
        denied(listings.cancel(seller, current, false));
        denied(listings.purchase(buyer, current, 1200));
        listings.purchase(other, current, 1200).join();
        assertEquals(10000, balance(buyer));
        assertEquals(8800, balance(other));
        restart();
        time = time.plusSeconds(3600);
        denied(listings.purchase(buyer, lot(first.id()), 1500));
        assertEquals(1, listings.expire().join());
        assertEquals(0, listings.expire().join());
        payments.pump().join();
        assertEquals(11040, balance(seller));
        assertEquals(1, rows(other, View.PICKUP).size());
        assertEquals(5, receipts.size());
    }

    @Test
    void adminCancellationRefundsAndReturns() {
        Lot auction = list(seller, true);
        listings.purchase(buyer, auction, 1800).join();
        listings.cancel(other, lot(auction.id()), true).join();
        assertEquals(10000, balance(buyer));
        assertEquals(1, rows(seller, View.PICKUP).size());
        assertTrue(rows(seller, View.SOLD).isEmpty());
    }

    @Test
    void failedPaymentAndStalePrice() {
        var goods = list(seller, false);
        listings.price(seller, goods, 12000).join();
        denied(listings.purchase(buyer, goods, 1000));
        denied(listings.purchase(buyer, lot(goods.id()), 12000));
        assertEquals(State.OPEN, lot(goods.id()).state());
        assertEquals(10000, balance(buyer));
        time = time.plus(Duration.ofDays(8));
        listings.expire().join();
        assertEquals(1, rows(seller, View.PICKUP).size());
    }

    @Test
    void walletCommittedThenTimeoutReplaysSameId() {
        var goods = list(seller, false);
        loseNextReceipt.set(true);
        assertThrows(CompletionException.class, () -> listings.purchase(buyer, goods, 1000).join());
        assertEquals(State.CHARGING, lot(goods.id()).state());
        assertEquals(9000, balance(buyer));
        restart();
        time = time.plusSeconds(20);
        payments.pump().join();
        assertEquals(9000, balance(buyer));
        assertEquals(10850, balance(seller));
        assertEquals(3, receipts.size());
        assertEquals(1, rows(buyer, View.PICKUP).size());
    }

    @Test
    void overLimitCreditsAreNeverSilentlyLost() {
        balances.put(seller.id(), coin.maximum());
        listings.purchase(buyer, list(seller, false), 1000).join();
        assertEquals(1, db.status().join().blocked());
        UUID rejected = UUID.fromString(payments.blocked().join().getFirst().split(" ")[0]);
        balances.put(seller.id(), 0L);
        payments.retry(rejected).join();
        denied(payments.retry(rejected));
        assertEquals(950, balance(seller));
        assertEquals(0, db.status().join().blocked());
    }

    @Test
    void uncertainTransfersRequireRestartAndCorrectToken() {
        long id = listings.stage(draft(seller, false)).join();
        assertTrue(rows(other, View.MARKET).isEmpty());
        denied(listings.reconcile(id, id, true));
        restart();
        assertEquals(1, listings.uncertain().join().size());
        listings.reconcile(id, id, true).join();
        listings.cancel(seller, lot(id), false).join();
        var reserved = listings.reserve(seller, lot(id)).join();
        restart();
        denied(listings.reconcile(id, id, false));
        listings.reconcile(id, reserved.token(), false).join();
        assertEquals(State.READY, lot(id).state());
    }

    @Test
    void fiveSeatsIncludeInvitesPermissionsAndFormerStaff() {
        var shop = open();
        var staff = new ArrayList<User>();
        for (int i = 0; i < 5; i++) {
            staff.add(user("member" + i));
            shops.invite(seller, shop, staff.getLast()).join();
        }
        denied(shops.invite(seller, shop, other));
        var helper = staff.getFirst();
        var invitation = shops.invitations(helper).join().getFirst();
        shops.respond(helper, invitation, true).join();
        denied(shops.respond(helper, invitation, true));
        denied(shops.invite(helper, shop, buyer));
        denied(shops.name(helper, shop, "劫持", "", rules));
        var item = list(helper, false);
        assertNull(item.shopName());
        assertNull(item.shopId());
        denied(listings.cancel(seller, item, false));
        var team = shops.team(seller).join();
        shops.remove(seller, shop, team.people().get(1)).join();
        assertNull(lot(item.id()).shopId());
        shops.invite(seller, shop, other).join();
        time = time.plus(Duration.ofDays(3));
        assertTrue(shops.invitations(other).join().isEmpty());
    }

    @Test
    void paidShopEditsSearchAndDissolve() {
        var shop = open();
        assertEquals(8000, balance(seller));
        denied(shops.name(other, null, shop.title(), "", rules));
        assertEquals(10000, balance(other));
        shops.name(seller, shop, "新店", "", rules).join();
        assertEquals(7500, balance(seller));
        var renamed = shops.team(seller).join().shop();
        shops.decorate(seller, renamed, "林间小屋", "CAKE").join();
        var current = catalog.stores("林间", 0).join().items().getFirst();
        var goods = list(seller, false);
        assertEquals(0, catalog.browse(other, Query.of(View.MARKET).search("新店")).join().rows().total());
        for (String term : List.of("ALICE", "Diamond"))
            assertEquals(0, catalog.browse(other, Query.of(View.MARKET).search(term)).join().rows().total());
        assertEquals(1, catalog.browse(other, Query.of(View.MARKET).search("钻石")).join().rows().total());
        assertEquals(0, catalog.browse(other, Query.of(View.MARKET).search("%")).join().rows().total());
        shops.close(seller, current).join();
        assertNull(lot(goods.id()).shopName());
    }

    @Test
    void failedCreationReleasesNameAndMembership() {
        balances.put(seller.id(), 0L);
        denied(shops.name(seller, null, "可可小铺", "", rules));
        assertNull(shops.team(seller).join().shop());
        assertTrue(catalog.stores("", 0).join().items().isEmpty());
        balances.put(seller.id(), 10000L);
        assertNotNull(open());
    }

    @Test
    void floatingRateChangesOnlyNewQuotesAndEventuallyFalls() {
        config.set("tax.mode", "floating");
        config.set("tax.floating.sales-per-step", 1);
        db.rules = load();
        var fixed = list(seller, false);
        var stale = draft(seller, false);
        listings.purchase(buyer, list(seller, false), 1000).join();
        denied(listings.stage(stale));
        assertEquals(200, lot(fixed.id()).rate());
        assertEquals(250, catalog.quote(seller).join().rate());
        assertEquals(800, db.rules.tax().rate(1000));
        time = time.plus(Duration.ofDays(2));
        assertEquals(200, catalog.quote(seller).join().rate());
    }

    @Test
    void boundedWindowsAndInput() {
        assertEquals(0, Window.clamp(112, 112));
        assertEquals(112, Window.clamp(224, 113));
        assertEquals(0, Window.clamp(-5, 0));
        assertThrows(MarketException.class, () -> MarketException.clean("a\nb", 12, false));
        assertThrows(MarketException.class, () -> MarketException.clean("§6c", 12, false));
        assertThrows(MarketException.class, () -> MarketException.clean("a".repeat(17), 16, false));
    }

    @Test
    void menuEditsPersistAndRejectStaleOrBadSettings() throws Exception {
        var file = temp.resolve("config.yml");
        Files.copy(Path.of("src/main/resources/config.yml"), file);
        String original = Files.readString(file);
        var currencies = Map.of("coin", coin);
        var fixed = new RuleEditor.Change(RuleEditor.Setting.FIXED, rules, "3.25");
        var competing = new RuleEditor.Change(RuleEditor.Setting.CREATE, rules, "0");
        var updated = RuleEditor.save(file, currencies, rules, fixed);
        assertEquals(325, updated.tax().fixed());
        assertEquals(original, Files.readString(temp.resolve("config.before-menu.yml")));
        assertThrows(MarketException.class, () -> RuleEditor.save(file, currencies, updated, competing));
        var invalid = new RuleEditor.Change(RuleEditor.Setting.PARTNERS, updated, 6);
        assertThrows(MarketException.class, () -> RuleEditor.save(file, currencies, updated, invalid));
        config.load(file.toFile());
        assertEquals(updated, load());
        var switched = RuleEditor.save(
            file, currencies, updated, new RuleEditor.Change(RuleEditor.Setting.MODE, updated, "floating"));
        assertTrue(switched.tax().floating());
        for (var setting : RuleEditor.Setting.values()) {
            assertNotNull(config.get(setting.path));
            assertNotNull(setting.parse(switched, setting.display.apply(switched)));
        }
    }

    @Test
    void zeroFeeCreationClearsInvitesWithoutWalletWrites() {
        config.set("shop.create", "0");
        config.set("shop.rename", "0");
        rules = load();
        db.rules = rules;
        Shop store = open();
        shops.invite(seller, store, other).join();
        shops.name(other, null, "新店", "欢迎", rules).join();
        shops.name(seller, store, "改名", "", rules).join();
        assertTrue(receipts.isEmpty());
        assertTrue(shops.invitations(other).join().isEmpty());
        assertEquals("改名", shops.team(seller).join().shop().title());
    }

    @Test
    void privacyRevocationAndReinviteHaveDistinctTokens() {
        var shop = open();
        var initial = catalog.account(other).join().profile();
        var closed = new Profile("没有空位", false, false);
        shops.updateProfile(other, initial, closed).join();
        denied(shops.invite(seller, shop, other));
        shops.updateProfile(other, closed, initial).join();
        shops.invite(seller, shop, other).join();
        var old = shops.invitations(other).join().getFirst();
        shops.remove(seller, shop, shops.team(seller).join().people().getLast()).join();
        shops.invite(seller, shop, other).join();
        denied(shops.respond(other, old, true));
        assertNull(shops.team(other).join().shop());
    }

    @Test
    void pauseProtectsNewActionsButAllowsReturningGoods() {
        var goods = list(seller, false);
        db.paused = true;
        denied(listings.purchase(buyer, goods, 1000));
        denied(listings.stage(draft(seller, false)));
        denied(shops.name(seller, null, "暂停", "", rules));
        listings.cancel(seller, goods, false).join();
        assertEquals(1, rows(seller, View.PICKUP).size());
        assertEquals(1, receipts.size()); // 暂停前收取过一次上架费
    }

    @Test
    void newBidRejectedByWalletLeavesPreviousEscrowIntact() {
        var auction = list(seller, true);
        listings.purchase(buyer, auction, 1100).join();
        denied(listings.purchase(other, lot(auction.id()), 20000));
        assertEquals(buyer, lot(auction.id()).bidder());
        assertEquals(8900, balance(buyer));
        assertEquals(10000, balance(other));
        time = time.plusSeconds(3601);
        listings.expire().join();
        payments.pump().join();
        assertEquals(10945, balance(seller));
        assertEquals(1, rows(buyer, View.PICKUP).size());
    }

    @Test
    void storeSearchAndRowsStayBoundedWithLargeCatalog() {
        var sample = list(seller, false);
        sql.transaction(tx -> {
               // 仅用于测试的批量造数。构造 10,000 份商品，其中一半属于不同分类。
               tx.update("WITH RECURSIVE nums(n) AS (SELECT 2 UNION ALL SELECT n+1 FROM nums WHERE n<10000) "
                       + "INSERT INTO " + db.lots
                       + " (id,ver,phase,seller,seller_name,material,title,keywords,category,qty,payload,"
                       + "auction,price,rate,increment_by,ends,changed) "
                       + ("SELECT n,n,phase,seller,seller_name,material,title,keywords,CASE WHEN n%2=0 THEN "
                           + "'BLOCK' ELSE category END,")
                       + "qty,payload,auction,n,rate,increment_by,ends,changed FROM nums," + db.lots + " WHERE id=?",
                   sample.id());
               return null;
           })
            .join();
        var query = Query.of(View.MARKET);
        var page = catalog.browse(other, query).join();
        assertEquals(10000, page.rows().total());
        assertEquals(28, page.rows().items().size());
        assertEquals(10000, page.rows().items().getFirst().id());
        assertEquals(5000, page.counts().count(Category.MINERAL));
        var filtered = catalog.browse(other, query.choose(Category.MINERAL).window(90000)).join();
        assertEquals(5000, filtered.rows().total());
        assertEquals(5000 % 28, filtered.rows().items().size());
        assertEquals(sample.id(), filtered.rows().items().getLast().id());
        assertEquals(0, catalog.browse(other, query.choose(Category.FOOD)).join().rows().total());
    }
@Test
    void typedNameSuspendsCategoriesAndViewChangesKeepFilters() {
        list(seller, false);
        list(other, true);
        var q = Query.of(View.FIXED).select(Set.of(Category.FOOD, Category.MAGIC)).order(1, false);
        assertEquals(0, catalog.browse(buyer, q).join().rows().total());
        var hit = q.search("钻石");
        assertEquals(1, catalog.browse(buyer, hit).join().rows().total());
        assertFalse(hit.filtered());
        assertEquals(1, catalog.browse(buyer, hit.saleMode(View.AUCTIONS)).join().rows().total());
        assertEquals(q, hit.saleMode(View.REQUESTS).saleMode(View.FIXED).search(""));
        assertEquals(0, catalog.browse(buyer, hit.search("")).join().rows().total());
        assertEquals(0, catalog.browse(buyer, q.search(seller.name())).join().rows().total());
    }

    @Test
    void directoryExcludesSelfAndCountsAllTypesOnlyWhileLive() {
        list(buyer, false);
        var sale = list(seller, false);
        var auction = list(seller, true);
        listings.funding.request(draft(seller, false)).join();
        var page = catalog.directory(buyer, "", 0, true, 0).join().rows();
        assertEquals(1, page.total());
        assertEquals(new Trader(seller, "", 1, 1, 1), page.items().getFirst());
        assertEquals(0, catalog.directory(buyer, "钻石", 1, true, 0).join().rows().total());
        assertEquals(1, catalog.directory(buyer, "LiC", 0, false, 0).join().rows().total());
        var shop = catalog.browse(buyer, Query.of(View.MARKET).bySeller(seller)).join().rows();
        assertEquals(3, shop.total());
        assertEquals(List.of(sale, auction), shop.items().subList(0,2));
        assertEquals(shop.items(), rows(seller, View.MINE));
        assertEquals(0, catalog.directory(seller, "Alice", 0, true, 0).join().rows().total());
        time = time.plus(Duration.ofDays(8));
        assertEquals(0, catalog.directory(buyer, "", 0, true, 0).join().rows().total());
    }

    @Test
    void headHasExactlyThreeNavigationStates() {
        assertEquals("进入 Alice 的店铺", TradeMenus.headHint(TradeMenus.Origin.PUBLIC, "Alice"));
        assertEquals("你已经在这家店铺里了", TradeMenus.headHint(TradeMenus.Origin.SHOP, "Alice"));
        assertEquals("这是你自己的商铺", TradeMenus.headHint(TradeMenus.Origin.SELF, "Alice"));
        assertEquals(View.AUCTIONS, BrowseMenus.next(View.FIXED));
        assertEquals(View.REQUESTS, BrowseMenus.next(View.AUCTIONS));
        assertEquals(View.DIRECTORY, BrowseMenus.next(View.REQUESTS));
        assertEquals(View.FIXED, BrowseMenus.next(View.DIRECTORY));
    }

    @Test
    void requestNeverGivesAwaySampleAndPaysOnlyAfterHandoff() {
        listings.funding.request(draft(buyer, false)).join();
        Lot order = rows(buyer, View.MINE).getFirst();
        assertTrue(order.demand());
        assertEquals(8900, balance(buyer));
        assertEquals(0, rows(other,View.FIXED).size());
        assertEquals(1, rows(other,View.REQUESTS).size());
        denied(listings.purchase(seller, order, order.price()));
        denied(listings.reserveSupply(buyer, order, new byte[]{1}));
        long token = listings.reserveSupply(seller, order, new byte[]{1, 2}).join();
        denied(listings.reserveSupply(other, order, new byte[]{2}));
        assertEquals(10000, balance(seller));
        assertTrue(rows(buyer, View.PICKUP).isEmpty());
        listings.supplied(order.id(), token, true).join();
        denied(listings.supplied(order.id(), token, true));
        assertEquals(10950, balance(seller));
        assertEquals(8900, balance(buyer));
        assertEquals(950, catalog.account(seller).join().income());
        assertEquals(1000, catalog.account(buyer).join().spent());
        Lot sold = rows(buyer, View.BOUGHT).getFirst();
        assertEquals(sold, rows(seller, View.SOLD).getFirst());
        assertArrayEquals(new byte[]{1,2}, listings.reserve(buyer,sold).join().data());
    }

    @Test
    void interruptedSupplyIsQuarantinedAndReconciledExactlyOnce() {
        listings.funding.request(draft(buyer, false)).join();
        Lot order = rows(buyer, View.MINE).getFirst();
        long token = listings.reserveSupply(seller,order,new byte[]{9}).join();
        restart();
        assertTrue(listings.uncertain().join().getFirst().contains(seller.key()));
        listings.reconcile(order.id(),token,true).join();
        denied(listings.reconcile(order.id(),token,true));
        assertEquals(10950,balance(seller));
        assertArrayEquals(new byte[]{9},listings.reserve(buyer,lot(order.id())).join().data());
    }

    @Test
    void unpaidListingNeverOpensAndFailedRequestNeverCreatesItem() {
        balances.put(seller.id(),0L);
        long id = listings.stage(draft(seller,false)).join();
        denied(listings.staged(id,true));
        assertTrue(rows(other, View.FIXED).isEmpty());
        assertEquals(1, rows(seller,View.PICKUP).size());
        denied(listings.funding.request(draft(seller,false)));
        assertEquals(1, rows(seller,View.PICKUP).size());
        assertTrue(rows(other,View.REQUESTS).isEmpty());
    }

    @Test
    void requestRepricingExpiryAndRelistConserveEscrow() {
        listings.funding.request(draft(buyer,false)).join();
        var first = rows(buyer,View.MINE).getFirst();
        listings.price(buyer, first, 1400).join();
        assertEquals(8500,balance(buyer));
        denied(listings.reserveSupply(seller,first,new byte[]{2}));
        listings.price(buyer, lot(first.id()), 800).join();
        assertEquals(9100,balance(buyer));
        time = time.plus(Duration.ofDays(8));
        listings.expire().join();
        payments.pump().join();
        assertEquals(9900,balance(buyer));
        var returned = rows(buyer,View.PICKUP).getFirst();
        denied(listings.reserve(buyer,returned));
        listings.funding.renew(buyer,returned,rules,500).join();
        assertEquals(9000,balance(buyer));
        listings.cancel(buyer,lot(first.id()),false).join();
        assertEquals(9800,balance(buyer));
        listings.dismiss(buyer,lot(first.id())).join();
        assertTrue(rows(buyer,View.PICKUP).isEmpty());
    }

    @Test
    void priceAndPaidRenewalInvalidateOlderConcurrentCheckouts() {
        var first = list(seller,false);
        time = time.plus(Duration.ofDays(2));
        listings.price(seller,first,1200).join();
        var repriced = lot(first.id());
        listings.funding.renew(seller,repriced,rules,500).join();
        var renewed = lot(first.id());
        assertEquals(time.plus(Duration.ofDays(7)).toEpochMilli(), renewed.ends());
        assertEquals(9800,balance(seller));
        denied(listings.funding.renew(seller,repriced,rules,500));
        var requests = new ArrayList<CompletableFuture<Void>>();
        for (int n=0;n<16;n++) {
            Lot stale = n%2==0 ? first : repriced;
            requests.add(CompletableFuture.runAsync(() -> denied(listings.purchase(buyer, stale, stale.price()))));
        }
        CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new)).join();
        assertEquals(10000, balance(buyer));
        assertEquals(9800,balance(seller));
        time = time.plus(Duration.ofDays(8));
        listings.expire().join();
        var returned = lot(first.id());
        listings.funding.renew(seller,returned,rules,500).join();
        denied(listings.reserve(seller,returned));
        assertEquals(9700,balance(seller));
        assertEquals(State.OPEN,lot(first.id()).state());
    }

    @Test
    void lateBidsCheckMinimumAtCommitAndRestartClockOnlyOnSuccess() {
        var first = list(seller,true);
        balances.put(buyer.id(),100000L);
        balances.put(other.id(),100000L);
        time = Instant.ofEpochMilli(first.ends()-61000);
        listings.purchase(buyer,first,1100).join();
        var live = lot(first.id());
        assertEquals(first.ends(),live.ends());
        time = time.plusSeconds(12);
        denied(listings.purchase(other,live,1200));
        denied(listings.purchase(other,live,11099));
        assertEquals(100000,balance(other));
        assertEquals(live.ends(),lot(live.id()).ends());
        listings.purchase(other,live,11100).join();
        assertEquals(100000,balance(buyer));
        var last=lot(live.id());
        assertEquals(time.toEpochMilli()+60000,last.ends());
        time = time.plusSeconds(47);
        listings.purchase(buyer,last,21100).join();
        assertEquals(time.toEpochMilli()+60000,lot(first.id()).ends());
        assertEquals(100000,balance(other));
        assertArrayEquals(new int[]{100,500,1000},AuctionMenu.steps(true));
        assertArrayEquals(new int[]{1,10,100},AuctionMenu.steps(false));
    }

    @Test
    void chargingTermsSurviveTimeoutAndConfigurationEdits() {
        var first=list(seller,false);
        loseNextReceipt.set(true);
        assertThrows(CompletionException.class,()->listings.funding.renew(seller,first,rules,500).join());
        assertEquals(9800,balance(seller));
        restart();
        time=time.plusSeconds(25);
        payments.pump().join();
        assertEquals(9800,balance(seller));
        assertEquals(State.OPEN,lot(first.id()).state());
        assertEquals(2,receipts.size());
        config.set("listing.publish-fee","0");
        assertThrows(MarketException.class,this::load);
        config.set("listing.publish-fee","1");
        config.set("auction.fixed-hours",3);
        assertThrows(MarketException.class,this::load);
        config.set("auction.fixed-hours",2);
        assertEquals(120,load().minutes());
        config.set("auction.fixed-hours",null);
        config.set("listing.publish-fee",null);
        config.set("listing.renew-fee",null);
        config.set("auction.default-minutes",10080);
        assertEquals(60,load().minutes());
        assertEquals(100,load().publishFee());
        assertEquals(100,load().renewFee());
    }


@Test
    void simultaneousSupplyReservesOneHandAndOnePayout() throws Exception {
        listings.funding.request(draft(buyer,false)).join();
        var live=rows(buyer,View.MINE).getFirst();
        try (var executor = Executors.newFixedThreadPool(6)) {
            var attempts = new ArrayList<Future<Long>>();
            for (int i=0;i<12;i++) attempts.add(executor.submit(() -> {
                try { return listings.reserveSupply(seller, live, new byte[]{1}).join(); }
                catch (CompletionException e) { assertInstanceOf(MarketException.class,e.getCause()); return 0L; }
            }));
            List<Long> won=new ArrayList<>();
            for (var task:attempts) { long id=task.get(); if (id>0) won.add(id); }
            assertEquals(1,won.size());
            listings.supplied(live.id(),won.getFirst(),true).join();
            assertEquals(10950,balance(seller));
            assertEquals(1,rows(buyer,View.PICKUP).size());
            assertEquals(2,receipts.size());
        }
    }

    @Test
    void cancelledSaleCannotBeBoughtAndFailedRenewalDoesNotExtend() {
        var first=list(seller,false);
        balances.put(seller.id(),0L);
        time=time.plus(Duration.ofDays(3));
        denied(listings.funding.renew(seller,first,rules,500));
        var same=lot(first.id());
        assertEquals(first.ends(),same.ends());
        assertEquals(State.OPEN,same.state());
        listings.cancel(seller,same,false).join();
        denied(listings.purchase(buyer,same,1000));
        var returned=lot(first.id());
        denied(listings.funding.renew(seller,returned,rules,500));
        assertEquals(State.READY,lot(first.id()).state());
        assertEquals(10000,balance(buyer));
    }

    @Test
    void declinedFinalMinuteBidDoesNotExtendOrRefundLeader() {
        var first=list(seller,true);
        listings.purchase(buyer,first,1100).join();
        var high=lot(first.id());
        time=Instant.ofEpochMilli(first.ends()-49000);
        denied(listings.purchase(other,high,11100));
        assertEquals(first.ends(),lot(first.id()).ends());
        assertEquals(buyer,lot(first.id()).bidder());
        assertEquals(8900,balance(buyer));
        time=time.plusSeconds(50);
        listings.expire().join();
        payments.pump().join();
        assertEquals(1,rows(buyer,View.PICKUP).size());
    }

    @Test
    void feeLostReceiptNeverChargesTwiceAndCannotMintSample() {
        loseNextReceipt.set(true);
        assertThrows(CompletionException.class,()->listings.funding.request(draft(buyer,false)).join());
        assertEquals(8900,balance(buyer));
        restart();
        time=time.plusSeconds(20);
        payments.pump().join();
        assertEquals(8900,balance(buyer));
        assertEquals(1,receipts.size());
        var request=rows(buyer,View.MINE).getFirst();
        var handoff=listings.reserveSupply(seller,request,new byte[]{2}).join();
        listings.supplied(request.id(),handoff,false).join();
        assertTrue(rows(buyer,View.PICKUP).isEmpty());
        assertEquals(10000,balance(seller));
        listings.cancel(buyer,lot(request.id()),false).join();
        assertEquals(9900,balance(buyer));
        denied(listings.reserve(buyer,lot(request.id())));
    }

    @Test
    void listingFeeReceiptIsRecoveredAfterRestart() {
        long id=listings.stage(draft(seller,false)).join();
        loseNextReceipt.set(true);
        assertThrows(CompletionException.class,()->listings.staged(id,true).join());
        assertEquals(State.CHARGING,lot(id).state());
        restart();
        time=time.plusSeconds(20);
        payments.pump().join();
        assertEquals(State.OPEN,lot(id).state());
        assertEquals(9900,balance(seller));
        assertEquals(1,receipts.size());
    }

    @Test
    void ownerCannotExtendAuctionWithBidOrChooseArbitraryDuration() {
        var sample=draft(seller,true);
        denied(listings.stage(new Draft(seller,null,sample.goods(),1000,30,500,rules)));
        denied(listings.stage(new Draft(seller,null,sample.goods(),1000,720,500,rules)));
        var first=list(seller,true);
        listings.purchase(buyer,first,1200).join();
        denied(listings.funding.renew(seller,lot(first.id()),rules,500));
        assertEquals(9900,balance(seller));
    }

}
