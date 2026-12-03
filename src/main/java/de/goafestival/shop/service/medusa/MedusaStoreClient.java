package de.goafestival.shop.service.medusa;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.goafestival.shop.service.medusa.dto.MedusaCart;
import de.goafestival.shop.service.medusa.dto.MedusaCompleteCartResult;
import de.goafestival.shop.service.medusa.dto.MedusaProduct;
import de.goafestival.shop.service.medusa.dto.MedusaRegion;
import de.goafestival.shop.service.medusa.dto.MedusaShippingOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Thin server-side wrapper around Medusa's public Store API (goa_webapp_shop_admin).
 * This app holds no product/price/cart data of its own - every call here hits Medusa
 * directly, so the storefront always reflects whatever is currently configured in the
 * Medusa Admin Dashboard.
 */
@Service
@EnableConfigurationProperties(MedusaProperties.class)
public class MedusaStoreClient {

    private static final Logger log = LoggerFactory.getLogger(MedusaStoreClient.class);

    private final RestClient restClient;
    private final MedusaProperties properties;

    /** Resolved once and reused - a festival shop doesn't need per-request region lookups. */
    private volatile MedusaRegion cachedDefaultRegion;

    /**
     * An empty, no-customer cart kept around purely to ask Medusa's cart-bound
     * /store/shipping-options route for the shop's full set of shipping options (see
     * listAllShippingOptions) - the "Versand und Abholung" info page has no real cart to use,
     * and Medusa's Store API doesn't offer a cart-less equivalent of that route.
     */
    private volatile String catalogCartId;

    public MedusaStoreClient(MedusaProperties properties) {
        this.properties = properties;
        this.restClient = RestClient.builder()
                .baseUrl(properties.getStoreApiUrl())
                .defaultHeader("x-publishable-api-key", properties.getPublishableApiKey())
                .defaultHeader("Content-Type", "application/json")
                .build();
    }

    /**
     * The region used for anonymous storefront visitors - the one whose countries include
     * app.medusa.default-country-code, or the first region Medusa returns if none match
     * (e.g. only one region exists yet, which is the common case for a small shop).
     */
    public MedusaRegion defaultRegion() {
        MedusaRegion region = cachedDefaultRegion;
        if (region != null) {
            return region;
        }
        List<MedusaRegion> regions = restClient.get()
                .uri("/store/regions")
                .retrieve()
                .body(RegionsResponse.class)
                .regions();
        if (regions == null || regions.isEmpty()) {
            throw new IllegalStateException("Medusa hat keine Region konfiguriert - "
                    + "im Medusa Admin unter Settings > Regions mindestens eine Region anlegen.");
        }
        region = regions.stream()
                .filter(r -> r.coversCountry(properties.getDefaultCountryCode()))
                .findFirst()
                .orElseGet(() -> {
                    log.warn("Keine Medusa-Region deckt Land '{}' ab - verwende die erste verfügbare Region '{}'.",
                            properties.getDefaultCountryCode(), regions.get(0).name());
                    return regions.get(0);
                });
        cachedDefaultRegion = region;
        return region;
    }

    public List<MedusaProduct> listProducts() {
        MedusaRegion region = defaultRegion();
        return restClient.get()
                .uri(uriBuilder -> uriBuilder.path("/store/products")
                        .queryParam("region_id", region.id())
                        .queryParam("limit", 20)
                        // "+" adds to Medusa's default field set rather than replacing it -
                        // metadata (preorder feature) and variants.inventory_quantity (stock
                        // cap on the add-to-cart/quantity form) aren't returned by default.
                        .queryParam("fields", "+metadata,+variants.inventory_quantity")
                        .build())
                .retrieve()
                .body(ProductsResponse.class)
                .products();
    }

    public MedusaProduct getProduct(String productId) {
        MedusaRegion region = defaultRegion();
        return restClient.get()
                .uri(uriBuilder -> uriBuilder.path("/store/products/{id}")
                        .queryParam("region_id", region.id())
                        // variants.options.option.title: the default "*variants.options" field
                        // already includes each option value's own scalar fields (value, ...)
                        // but not its parent option's title - needed to tell e.g. "Größe" and
                        // "Ausführung" values apart for the two-option variant picker.
                        // variants.images.url/variants.thumbnail: a variant's own media, distinct
                        // from the product's general gallery (see Variant.imageUrls()) -
                        // not in the Store API's default field set, but also not on its
                        // disallowed-fields list (verified against its query-config/disallow
                        // list source), so the usual "+" syntax reaches it. IMPORTANT: plain
                        // "+variants.images" (without ".url") returns nothing at all for this
                        // relation - verified empirically by diffing the raw API response
                        // against the product_variant_product_image table directly; the ".url"
                        // suffix is required to get Medusa to actually join and return it, same
                        // as variants.options.option.title above needing the parent's own field
                        // spelled out. Also verified (same way): whichever variant you ask for,
                        // its own "images" ALWAYS additionally includes the product's own
                        // first/rank-0 gallery image even with zero real link rows for it in
                        // that table - a confirmed Medusa 2.18.0 bug, unrelated to and not fixed
                        // by medusajs/medusa#15061 (that one's a dashboard-only display bug in
                        // its variant-media edit modal, not this API's actual response data).
                        // MedusaProduct.variantOnlyImageUrls() is written to tolerate this.
                        .queryParam("fields", "+metadata,+variants.inventory_quantity,+variants.sku,"
                                + "+variants.options.option.title,+variants.images.url,+variants.thumbnail")
                        .build(productId))
                .retrieve()
                .body(ProductResponse.class)
                .product();
    }

    /**
     * Every product/variant with a current price, for PriceHistoryService's daily price
     * tracking - unlike listProducts() (capped at 20, meant for the homepage), this pages
     * through Medusa's /store/products until exhausted so every variant actually gets tracked.
     */
    public List<MedusaProduct> listAllProductsForPriceTracking() {
        MedusaRegion region = defaultRegion();
        List<MedusaProduct> all = new java.util.ArrayList<>();
        int limit = 100;
        int offset = 0;
        while (true) {
            int currentOffset = offset;
            List<MedusaProduct> page = restClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/store/products")
                            .queryParam("region_id", region.id())
                            .queryParam("limit", limit)
                            .queryParam("offset", currentOffset)
                            .build())
                    .retrieve()
                    .body(ProductsResponse.class)
                    .products();
            if (page == null || page.isEmpty()) {
                break;
            }
            all.addAll(page);
            if (page.size() < limit) {
                break;
            }
            offset += limit;
        }
        return all;
    }

    public MedusaCart createCart() {
        MedusaRegion region = defaultRegion();
        return restClient.post()
                .uri("/store/carts")
                .body(Map.of("region_id", region.id()))
                .retrieve()
                .body(CartResponse.class)
                .cart();
    }

    public MedusaCart getCart(String cartId) {
        return restClient.get()
                .uri(uriBuilder -> uriBuilder.path("/store/carts/{id}")
                        // Medusa's default cart fields don't include a shipping method's
                        // display name (only its shipping_option_id), nor a line item's
                        // product's shipping profile - needed to tell which cart items need
                        // which shipping method when they don't all share one (see
                        // CheckoutController - e.g. a "pickup only" item mixed with a mailed one).
                        .queryParam("fields", "+shipping_methods.name,"
                                + "+items.product.shipping_profile.id,+items.product.shipping_profile.name")
                        .build(cartId))
                .retrieve()
                .body(CartResponse.class)
                .cart();
    }

    /**
     * metadata is e.g. a Trikot's Rückennummer/Name (see MedusaProduct.Variant.needsPersonalization())
     * - null/empty just omits the field. Medusa only merges this into an existing line item with
     * the exact same variant AND metadata (verified against its own getLineItemActionsStep); two
     * personalized items of the same variant with different metadata always stay separate line
     * items, each keeping its own Rückennummer/Name.
     */
    public MedusaCart addLineItem(String cartId, String variantId, int quantity, Map<String, Object> metadata) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("variant_id", variantId);
        body.put("quantity", quantity);
        if (metadata != null && !metadata.isEmpty()) {
            body.put("metadata", metadata);
        }
        return restClient.post()
                .uri("/store/carts/{id}/line-items", cartId)
                .body(body)
                .retrieve()
                .body(CartResponse.class)
                .cart();
    }

    public MedusaCart updateLineItemQuantity(String cartId, String lineItemId, int quantity) {
        return restClient.post()
                .uri("/store/carts/{cartId}/line-items/{lineItemId}", cartId, lineItemId)
                .body(Map.of("quantity", quantity))
                .retrieve()
                .body(CartResponse.class)
                .cart();
    }

    public void removeLineItem(String cartId, String lineItemId) {
        restClient.delete()
                .uri("/store/carts/{cartId}/line-items/{lineItemId}", cartId, lineItemId)
                .retrieve()
                .toBodilessEntity();
    }

    /** Email + shipping/billing address - see CheckoutController's address step. */
    public MedusaCart updateCart(String cartId, Map<String, Object> body) {
        return restClient.post()
                .uri("/store/carts/{id}", cartId)
                .body(body)
                .retrieve()
                .body(CartResponse.class)
                .cart();
    }

    /**
     * Returns EVERY shipping option reachable from the cart's sales channel, regardless of
     * which of the cart's items (if any) actually belong to that option's shipping profile -
     * Medusa does not filter this down to "only what's relevant" itself (verified directly
     * against its listShippingOptionsForCartWorkflow source: it filters by fulfillment set,
     * never by the cart's own line items' shipping profiles). Grouping/filtering by
     * shipping_profile_id against the cart's items is this app's job - see CheckoutController.
     */
    public List<MedusaShippingOption> listShippingOptions(String cartId) {
        return restClient.get()
                .uri(uriBuilder -> uriBuilder.path("/store/shipping-options")
                        .queryParam("cart_id", cartId)
                        // None of these three are confirmed default fields for this route -
                        // requesting all defensively. MedusaShippingOption.price() prefers
                        // calculated_price over the plain amount, whichever is set.
                        .queryParam("fields", "+calculated_price,+amount,+shipping_profile_id")
                        .build())
                .retrieve()
                .body(ShippingOptionsResponse.class)
                .shipping_options();
    }

    /**
     * Every shipping option the shop offers, for the public "Versand und Abholung" info page -
     * grouped/labelled by shipping_profile_id, same raw shape listShippingOptions(cartId)
     * returns for a real cart (see its own javadoc: not filtered by any cart's actual items,
     * only by the sales channel/fulfillment set reachable from it), just against a cached,
     * otherwise-unused cart instead of a customer's.
     */
    public List<MedusaShippingOption> listAllShippingOptions() {
        String cartId = catalogCartId;
        if (cartId != null) {
            try {
                return listShippingOptions(cartId);
            } catch (HttpClientErrorException.NotFound ignored) {
                // Fall through and mint a fresh one below.
            }
        }
        synchronized (this) {
            cartId = createCart().id();
            catalogCartId = cartId;
        }
        return listShippingOptions(cartId);
    }

    public MedusaCart addShippingMethod(String cartId, String shippingOptionId) {
        return restClient.post()
                .uri("/store/carts/{id}/shipping-methods", cartId)
                .body(Map.of("option_id", shippingOptionId))
                .retrieve()
                .body(CartResponse.class)
                .cart();
    }

    /** Reuses an existing payment collection for the cart if Medusa already has one. */
    public String createPaymentCollection(String cartId) {
        return restClient.post()
                .uri("/store/payment-collections")
                .body(Map.of("cart_id", cartId))
                .retrieve()
                .body(PaymentCollectionResponse.class)
                .payment_collection()
                .id();
    }

    public MedusaCart.PaymentCollection initPaymentSession(String paymentCollectionId, String providerId) {
        return restClient.post()
                .uri("/store/payment-collections/{id}/payment-sessions", paymentCollectionId)
                .body(Map.of("provider_id", providerId))
                .retrieve()
                .body(PaymentCollectionResponse.class)
                .payment_collection();
    }

    /**
     * Returns 200 for both a successfully placed order AND a recoverable failure (e.g.
     * payment not actually authorized yet) - see MedusaCompleteCartResult, which carries the
     * distinguishing "type" field. Never throws for that recoverable case.
     */
    public MedusaCompleteCartResult completeCart(String cartId) {
        return restClient.post()
                .uri("/store/carts/{id}/complete", cartId)
                .retrieve()
                .body(MedusaCompleteCartResult.class);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record RegionsResponse(List<MedusaRegion> regions) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ProductsResponse(List<MedusaProduct> products) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ProductResponse(MedusaProduct product) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CartResponse(MedusaCart cart) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ShippingOptionsResponse(List<MedusaShippingOption> shipping_options) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PaymentCollectionResponse(MedusaCart.PaymentCollection payment_collection) {
    }
}
