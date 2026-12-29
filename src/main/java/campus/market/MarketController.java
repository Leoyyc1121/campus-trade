package campus.market;

import campus.account.AccountController;
import campus.common.*;
import campus.trade.Order;
import campus.trade.PlaceCommand;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

import static campus.common.Support.*;

@RestController
@RequestMapping("/api/v1")
public class MarketController {
    private final MarketMapper mapper;
    private final ListingControl listing;
    private final CatalogControl catalog;
    private final BargainControl bargain;
    private final ImageStore images;
    private final AccountController accounts;

    MarketController(MarketMapper mapper, ListingControl listing, CatalogControl catalog,
                     BargainControl bargain, ImageStore images, @Lazy AccountController accounts) {
        this.mapper = mapper;
        this.listing = listing;
        this.catalog = catalog;
        this.bargain = bargain;
        this.images = images;
        this.accounts = accounts;
    }

    @PostMapping("/images")
    public ApiResult upload(@RequestParam MultipartFile file, @RequestParam String purpose) {
        field(!file.isEmpty() && file.getSize() <= Upload.MAX_BYTES, "file", "请选择单张不超过 5 MB 的照片");
        try {
            return ApiResult.ok(map("imageId", images.upload(new Upload(file.getBytes(), purpose))));
        } catch (IOException e) {
            throw new BizException("UNAVAILABLE", "照片暂时无法读取");
        }
    }

    @GetMapping("/images/{imageId}")
    public ResponseEntity<byte[]> image(@PathVariable String imageId) {
        return images.read(imageId);
    }

    @PostMapping("/products")
    public ApiResult publish(@RequestBody ListingDraft input) {
        return listingResult(listing.publishListing(input));
    }

    @PatchMapping("/products/{productId}")
    public ApiResult edit(@PathVariable String productId, @RequestBody ListingDraft input) {
        return listingResult(listing.editListing(productId, input));
    }

    @PutMapping("/products/{productId}/visibility")
    public ApiResult visibility(@PathVariable String productId, @RequestBody VisibilityCommand input) {
        return listingResult(listing.changeVisibility(new VisibilityCommand(productId, input.action(), input.reason(), null)));
    }

    private ApiResult listingResult(Product p) {
        return ApiResult.ok(map("productId", p.productId, "priceFen", p.priceFen, "priceVersion", p.priceVersion,
                "status", p.saleStatus, "visible", p.available(), "visibility", p.visibility, "sellerHidden", p.sellerHidden));
    }

    private static String optional(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    @GetMapping("/products")
    public ApiResult search(@RequestParam(required = false) String keyword, @RequestParam(required = false) String categoryId,
                            @RequestParam(required = false) String campus, @RequestParam(required = false) Long minPriceFen,
                            @RequestParam(required = false) Long maxPriceFen, @RequestParam(defaultValue = "1") int page,
                            @RequestParam(defaultValue = "latest") String sort) {
        return ApiResult.ok(catalog.findVisible(new SearchCriteria(optional(keyword), optional(categoryId),
                optional(campus), minPriceFen, maxPriceFen, page, sort)));
    }

    @GetMapping("/products/{productId}")
    public ApiResult detail(@PathVariable String productId) {
        return ApiResult.ok(catalog.detail(productId));
    }

    record FavoriteCommand(Boolean keep) {}

    @PutMapping("/me/favorites/{productId}")
    public ApiResult favorite(@PathVariable String productId, @RequestBody FavoriteCommand input) {
        field(input.keep() != null, "keep", "请选择收藏或移除");
        return ApiResult.ok(map("favorite", catalog.changeFavorite(productId, input.keep())));
    }

    @GetMapping("/me/favorites")
    public ApiResult favorites() { return ApiResult.ok(catalog.favorites()); }

    @GetMapping("/categories")
    public ApiResult categories(@RequestParam(required = false) String parentId) {
        return ApiResult.ok(mapper.categories(optional(parentId)));
    }

    @GetMapping("/me/products")
    public ApiResult myProducts(@RequestParam Map<String,String> input) {
        return ApiResult.ok(catalog.manage(false, input));
    }

    @GetMapping("/admin/products")
    public ApiResult inspectProducts(@RequestParam Map<String,String> input) {
        return ApiResult.ok(catalog.manage(true, input));
    }

    record ChatCommand(String productId) {}
    record SendCommand(String clientMessageId, String body) {}
    record FoldCommand(Boolean folded) {}

    @Transactional
    @PostMapping("/conversations")
    public ApiResult openChat(@RequestBody ChatCommand input) {
        String buyer = actor();
        ListingDraft.text(input.productId(), "productId", 32);
        Product p = mapper.lockProduct(input.productId());
        require(!buyer.equals(p.sellerId), "FORBIDDEN", "不能向自己发起咨询");
        Conversation chat = mapper.findChat(p.productId, buyer);
        if (chat == null) {
            boolean bookedByMe = p.saleStatus == SaleStatus.RESERVED && p.visibility == Visibility.PUBLIC
                    && buyer.equals(mapper.reservedBy(p.productId));
            require(p.available() || bookedByMe, "CONFLICT", "该商品已不可发起新会话");
            chat = new Conversation();
            chat.conversationId = id("H");
            chat.buyerId = buyer;
            chat.sellerId = p.sellerId;
            chat.productId = p.productId;
            mapper.saveChat(chat);
        } else {
            require(chat.checkParticipant(buyer), "FORBIDDEN", "无权访问此会话");
            if (chat.foldedBy.remove(buyer)) mapper.updateFold(chat, buyer);
        }
        return ApiResult.ok(map("conversationId", chat.conversationId));
    }

    private Conversation authorizedChat(String id, String actor, boolean lock) {
        Conversation chat = mapper.chat(id, lock);
        require(chat != null && chat.checkParticipant(actor), "FORBIDDEN", "无权访问此会话");
        return chat;
    }

    private void chatInfo(Map<String,Object> row) {
        row.put("otherName", accounts.publicProfile((String) row.get("otherId")).get("nickname"));
        row.put("available", "AVAILABLE".equals(row.get("productStatus")) && "PUBLIC".equals(row.get("visibility")));
        CatalogControl.attachCover(row);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @GetMapping("/me/conversations")
    public ApiResult chats() {
        Map<String,Object> page = mapper.chats(actor());
        MarketMapperImpl.items(page).forEach(this::chatInfo);
        return ApiResult.ok(page);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @GetMapping("/conversations/{conversationId}/messages")
    public ApiResult history(@PathVariable String conversationId) {
        String actor = actor();
        Map<String,Object> page = mapper.history(authorizedChat(conversationId, actor, false), actor);
        chatInfo(page);
        return ApiResult.ok(page);
    }

    @Transactional
    @PostMapping("/conversations/{conversationId}/messages")
    public ApiResult send(@PathVariable String conversationId, @RequestBody SendCommand input) {
        String actor = actor();
        Conversation chat = authorizedChat(conversationId, actor, true);
        ListingDraft.text(input.clientMessageId(), "clientMessageId", 32);
        Message msg = new Message();
        msg.senderId = actor;
        msg.clientMessageId = input.clientMessageId();
        msg.conversationId = chat.conversationId;
        msg.body = input.body();
        chat.bind(mapper);
        Message saved = chat.appendMessage(msg);
        if (saved == msg) accounts.emit(new TradeEvent(saved.messageId, chat.other(actor), "MESSAGE", conversationId));
        return ApiResult.ok(map("messageId", saved.messageId, "clientMessageId", saved.clientMessageId, "saved", true,
                "senderId", actor, "sentAt", saved.sentAt, "body", saved.body));
    }

    @Transactional
    @PutMapping("/conversations/{conversationId}/fold")
    public ApiResult fold(@PathVariable String conversationId, @RequestBody FoldCommand input) {
        String actor = actor();
        Conversation chat = authorizedChat(conversationId, actor, true);
        field(input.folded() != null, "folded", "请选择折叠或恢复");
        if (input.folded()) chat.fold(actor);
        else chat.foldedBy.remove(actor);
        mapper.updateFold(chat, actor);
        return ApiResult.ok(map("folded", chat.foldedBy.contains(actor)));
    }

    private ApiResult offerResult(BargainOffer offer) {
        return ApiResult.ok(map("offerId", offer.offerId, "roundNo", offer.activeRoundNo, "status", offer.status,
                "amountFen", offer.current.amountFen(), "proposerId", offer.current.proposerId()));
    }

    @PostMapping("/offers")
    public ApiResult offer(@RequestBody OfferCommand input) { return offerResult(bargain.makeOffer(input)); }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    @GetMapping("/me/offers")
    public ApiResult offers(@RequestParam(required = false) String side, @RequestParam(required = false) String productId,
                            @RequestParam(required = false) String offerId) {
        field(side == null || "sent".equals(side) || "received".equals(side), "side", "请选择发出或收到的议价");
        var page = mapper.myOffers(actor(), side, optional(productId), optional(offerId));
        for (var row : MarketMapperImpl.items(page)) {
            CatalogControl.attachCover(row);
            String other = (String) row.get(actor().equals(row.get("buyerId")) ? "sellerId" : "buyerId");
            row.put("otherName", accounts.publicProfile(other).get("nickname"));
        }
        return ApiResult.ok(page);
    }

    @PostMapping("/offers/{offerId}/responses")
    public ApiResult respond(@PathVariable String offerId, @RequestBody OfferCommand input) {
        return offerResult(bargain.respond(new OfferCommand(null, null, input.amountFen(), input.roundNo(), input.action(), offerId)));
    }

    @PostMapping("/offers/{offerId}/accept")
    public ApiResult accept(@PathVariable String offerId, @RequestBody AcceptCommand input) {
        Order order = bargain.acceptActiveOffer(new AcceptCommand(input.roundNo(), input.requestKey(), offerId));
        return ApiResult.ok(map("orderId", order.orderId, "agreedFen", order.agreedFen, "status", order.status));
    }

    // 仅供订单和案件子系统在各自事务内调用，不发布成 HTTP 入口。
    @Transactional(propagation = Propagation.MANDATORY)
    public Product reserve(PlaceCommand cmd) { return bargain.reserve(cmd); }

    private Product occupied(String productId) {
        Product p = mapper.lockProduct(productId);
        p.occupyingOrder = mapper.occupyingOrder(productId);
        return p;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void release(String productId, String orderId) {
        Product p = occupied(productId);
        p.release(orderId);
        listing.save(p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void markSold(String productId, String orderId) {
        Product p = occupied(productId);
        p.markSold(orderId);
        listing.save(p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireRepost(String productId, String orderId) {
        Product p = occupied(productId);
        p.verifyOccupancy(orderId);
        p.requireRepost();
        listing.save(p);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void restrict(VisibilityCommand cmd) {
        listing.changeVisibility(new VisibilityCommand(cmd.productId(), "RESTRICT", cmd.reason(), cmd.caseId()));
    }

    public String productSeller(String productId) { return mapper.productSeller(productId); }

    @Transactional(propagation = Propagation.MANDATORY)
    public String evidence(String actor, String ref) {
        if (actor == null || ref == null || ref.isBlank()) return null;
        if (ref.startsWith("I")) return images.capture(actor, ref);
        if (ref.startsWith("P")) return mapper.productEvidence(actor, ref);
        String[] parts = ref.split(":", -1);
        if (parts.length == 2 && parts[0].startsWith("H") && parts[1].startsWith("M"))
            return mapper.messageEvidence(actor, parts[0], parts[1]);
        if (parts.length == 1 && ref.startsWith("M")) return mapper.messageEvidence(actor, null, ref);
        return null;
    }
}
