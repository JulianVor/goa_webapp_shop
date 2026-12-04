package de.goafestival.shop.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.goafestival.shop.service.medusa.MedusaStoreClient;
import de.goafestival.shop.service.medusa.dto.MedusaCart;
import de.goafestival.shop.service.medusa.dto.MedusaProduct;
import de.goafestival.shop.service.medusa.dto.MedusaShippingOption;
import de.goafestival.shop.service.pricing.PriceDisplay;
import de.goafestival.shop.service.pricing.PriceHistoryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The public storefront: product list/detail and a session-cookie-based cart, both
 * backed entirely by Medusa's Store API (see MedusaStoreClient) - this app stores no
 * product or cart data of its own.
 */
@Controller
public class StorefrontController {

    private static final Logger log = LoggerFactory.getLogger(StorefrontController.class);
    private static final String CART_COOKIE = CartCookie.NAME;

    private final MedusaStoreClient medusaStoreClient;
    private final PriceHistoryService priceHistoryService;
    private final ObjectMapper objectMapper;

    public StorefrontController(MedusaStoreClient medusaStoreClient, PriceHistoryService priceHistoryService,
                                 ObjectMapper objectMapper) {
        this.medusaStoreClient = medusaStoreClient;
        this.priceHistoryService = priceHistoryService;
        this.objectMapper = objectMapper;
    }

    @ModelAttribute("hasCartCookie")
    public boolean hasCartCookie(@CookieValue(name = CART_COOKIE, required = false) String cartId) {
        return cartId != null;
    }

    @GetMapping("/warenkorb/anzahl")
    public ResponseEntity<Integer> cartCount(@CookieValue(name = CART_COOKIE, required = false) String cartId) {
        int count = 0;
        if (cartId != null) {
            try {
                count = medusaStoreClient.getCart(cartId).itemCount();
            } catch (HttpClientErrorException.NotFound ignored) {
                // The visitor's cookie can outlive the cart in Medusa.
            }
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(count);
    }

    @GetMapping("/")
    public String home(Model model) {
        List<MedusaProduct> products = medusaStoreClient.listProducts().stream()
                .filter(product -> !product.isPreorderExpired())
                .sorted(Comparator.comparing(MedusaProduct::isPreorder).reversed())
                .toList();
        model.addAttribute("products", products);
        model.addAttribute("priceDisplays", priceDisplaysByProductId(products));
        return "home";
    }

    /** The card price (cheapest orderable variant) per product, keyed by product id - see PriceHistoryService. */
    private Map<String, PriceDisplay> priceDisplaysByProductId(List<MedusaProduct> products) {
        Map<String, PriceDisplay> displays = new HashMap<>();
        for (MedusaProduct product : products) {
            MedusaProduct.Variant variant = product.lowestPricedVariant();
            if (variant != null) {
                displays.put(product.id(), priceHistoryService.resolve(variant));
            }
        }
        return displays;
    }

    /**
     * A preorder item past its deadline is treated as gone, not just unorderable - 404
     * rather than rendering the page, so a shared/bookmarked link doesn't linger as a dead
     * end that still shows an (uncompletable) order form.
     */
    @GetMapping("/produkte/{id}")
    public String productDetail(@PathVariable String id, Model model) {
        MedusaProduct product = medusaStoreClient.getProduct(id);
        if (product.isPreorderExpired()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Vorbestellfrist abgelaufen");
        }
        model.addAttribute("product", product);

        // resolveAll() instead of resolve() per variant in a loop: a product with many variants
        // (e.g. a Trikot's Größe x Ausführung combinations) otherwise did 2 sequential database
        // round-trips PER variant just to render its own detail page - see its javadoc.
        Map<String, PriceDisplay> variantPrices = product.variants() != null
                ? priceHistoryService.resolveAll(product.variants())
                : Map.of();
        model.addAttribute("variantPrices", variantPrices);
        MedusaProduct.Variant lowestVariant = product.lowestPricedVariant();
        model.addAttribute("initialPrice", lowestVariant != null ? variantPrices.get(lowestVariant.id()) : null);
        model.addAttribute("variantDataJson", variantDataJson(product));
        return "product-detail";
    }

    /**
     * Serialized for product-detail.html/shop.js - client-side JS reads this for every product
     * with variants (not just the two-option picker) to: resolve which variant matches the
     * current selection without a server round-trip, know whether it needs Rückennummer/Name
     * fields, and add the variant's own image(s) genuinely exclusive to it (see
     * MedusaProduct.variantOnlyImageUrls()) on top of the product's general gallery (always
     * shown as-is) while it's selected - see shop.js updateGallery().
     */
    private String variantDataJson(MedusaProduct product) {
        List<Map<String, Object>> entries = new ArrayList<>();
        if (product.variants() != null) {
            for (MedusaProduct.Variant variant : product.variants()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("id", variant.id());
                entry.put("soldOut", variant.isSoldOut());
                entry.put("needsPersonalization", variant.needsPersonalization());
                entry.put("options", variant.optionValuesByTitle());
                entry.put("images", product.variantOnlyImageUrls(variant));
                entries.add(entry);
            }
        }
        try {
            return objectMapper.writeValueAsString(entries);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            log.warn("Konnte Variantendaten für Produkt {} nicht serialisieren", product.id(), e);
            return "[]";
        }
    }

    @GetMapping("/warenkorb")
    public String cart(@CookieValue(name = CART_COOKIE, required = false) String cartId, Model model) {
        MedusaCart cart = cartId != null ? medusaStoreClient.getCart(cartId) : null;
        model.addAttribute("cart", cart);
        addCartProductDetails(cart, model);
        return "cart";
    }

    /**
     * How high the quantity field for each line item may go - Medusa's own stock check
     * (confirmInventoryStep) ultimately decides, but without this the number input let
     * someone type/scroll well past what's actually in stock before finding out via a
     * rejected request. Null (no entry in the map) means no cap - either not stock-managed
     * or backorders are allowed for that variant.
     */
    private void addCartProductDetails(MedusaCart cart, Model model) {
        Map<String, MedusaProduct> products = new HashMap<>();
        Map<String, Integer> maxQuantities = new HashMap<>();
        model.addAttribute("cartProducts", products);
        model.addAttribute("maxQuantities", maxQuantities);
        if (cart == null || cart.items() == null) return;

        for (MedusaCart.LineItem item : cart.items()) {
            if (item.product_id() == null) continue;
            try {
                MedusaProduct product = products.computeIfAbsent(item.product_id(), medusaStoreClient::getProduct);
                if (product.variants() == null) continue;
                product.variants().stream()
                        .filter(variant -> variant.id().equals(item.variant_id()) && !Boolean.TRUE.equals(variant.allow_backorder()))
                        .map(MedusaProduct.Variant::inventory_quantity)
                        .filter(Objects::nonNull)
                        .findFirst().ifPresent(quantity -> maxQuantities.put(item.id(), quantity));
            } catch (HttpClientErrorException.NotFound ignored) {
                // An unpublished product must still be removable from an existing cart.
            }
        }
    }

    @PostMapping("/warenkorb/hinzufuegen")
    public String addToCart(@RequestParam String productId,
                             @RequestParam String variantId,
                             @RequestParam(defaultValue = "1") int quantity,
                             @RequestParam(required = false) String rueckennummer,
                             @RequestParam(required = false) String rueckenname,
                             @CookieValue(name = CART_COOKIE, required = false) String cartId,
                             HttpServletRequest request, HttpServletResponse response,
                             RedirectAttributes redirectAttributes) {
        Map<String, Object> metadata = null;
        MedusaProduct.Variant variant = findVariant(productId, variantId);
        if (variant != null && variant.needsPersonalization()) {
            String number = rueckennummer != null ? rueckennummer.trim() : "";
            String name = rueckenname != null ? rueckenname.trim() : "";
            if (number.isEmpty() || name.isEmpty()) {
                redirectAttributes.addFlashAttribute("error",
                        "Bitte Rückennummer und Name für die Personalisierung angeben.");
                return "redirect:/produkte/" + productId;
            }
            metadata = Map.of("rueckennummer", number, "rueckenname", name);
        }

        String effectiveCartId = cartId;
        if (effectiveCartId == null) {
            MedusaCart newCart = medusaStoreClient.createCart();
            effectiveCartId = newCart.id();
            response.addHeader("Set-Cookie", ResponseCookie.from(CART_COOKIE, effectiveCartId)
                    .path("/")
                    .maxAge(java.time.Duration.ofDays(30))
                    .httpOnly(true)
                    .sameSite("Lax")
                    .secure(request.isSecure())
                    .build().toString());
        }
        try {
            medusaStoreClient.addLineItem(effectiveCartId, variantId, quantity, metadata);
            redirectAttributes.addFlashAttribute("success", "Zum Warenkorb hinzugefügt.");
        } catch (HttpClientErrorException e) {
            // Most commonly Medusa's own stock check (confirmInventoryStep) rejecting a
            // quantity beyond what's actually available - surfaced as a flash message
            // instead of an uncaught exception/500 page.
            redirectAttributes.addFlashAttribute("error",
                    "Die gewünschte Menge ist leider nicht verfügbar. Bitte wähle eine kleinere Menge.");
        }
        return "redirect:/warenkorb";
    }

    /**
     * Null if the product/variant is gone, or has no variant matching variantId - addLineItem
     * below fails clearly on its own in that case, same as before this lookup existed. Used to
     * check MedusaProduct.Variant.needsPersonalization() (e.g. a Trikot's "Personalisierte
     * Nummer / Name") server-side - the client-side toggle in shop.js is only a convenience;
     * never trust the submitted Rückennummer/Name fields alone without this.
     */
    private MedusaProduct.Variant findVariant(String productId, String variantId) {
        try {
            MedusaProduct product = medusaStoreClient.getProduct(productId);
            return product.variants() == null ? null : product.variants().stream()
                    .filter(v -> variantId.equals(v.id())).findFirst().orElse(null);
        } catch (HttpClientErrorException.NotFound e) {
            return null;
        }
    }

    @PostMapping("/warenkorb/menge")
    public String updateQuantity(@RequestParam String lineItemId, @RequestParam int quantity,
                                  @CookieValue(name = CART_COOKIE, required = false) String cartId,
                                  RedirectAttributes redirectAttributes) {
        if (cartId != null) {
            try {
                medusaStoreClient.updateLineItemQuantity(cartId, lineItemId, quantity);
            } catch (HttpClientErrorException e) {
                redirectAttributes.addFlashAttribute("error",
                        "Die gewünschte Menge ist leider nicht verfügbar. Bitte wähle eine kleinere Menge.");
            }
        }
        return "redirect:/warenkorb";
    }

    @PostMapping("/warenkorb/entfernen")
    public String removeFromCart(@RequestParam String lineItemId,
                                  @CookieValue(name = CART_COOKIE, required = false) String cartId) {
        if (cartId != null) {
            medusaStoreClient.removeLineItem(cartId, lineItemId);
        }
        return "redirect:/warenkorb";
    }

    @GetMapping("/wartung")
    public String maintenance() {
        return "maintenance";
    }

    @GetMapping("/impressum")
    public String impressum() {
        return "legal/impressum";
    }

    @GetMapping("/agb")
    public String agb() {
        return "legal/agb";
    }

    @GetMapping("/widerruf")
    public String widerruf() {
        return "legal/widerruf";
    }

    @GetMapping("/datenschutz")
    public String datenschutz() {
        return "legal/datenschutz";
    }

    @GetMapping("/muster-widerrufsformular")
    public String musterWiderrufsformular() {
        return "legal/muster-widerrufsformular";
    }

    @GetMapping("/versand-und-abholung")
    public String versandUndAbholung(Model model) {
        List<MedusaShippingOption> options = List.of();
        try {
            options = medusaStoreClient.listAllShippingOptions();
        } catch (RestClientException e) {
            log.warn("Versandoptionen für /versand-und-abholung konnten nicht geladen werden ({})", e.getMessage());
        }
        model.addAttribute("shippingOptions", options);
        model.addAttribute("currencyCode", medusaStoreClient.defaultRegion().currency_code());
        return "legal/versand-und-abholung";
    }
}
