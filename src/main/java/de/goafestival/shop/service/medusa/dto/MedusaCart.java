package de.goafestival.shop.service.medusa.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@JsonIgnoreProperties(ignoreUnknown = true)
public record MedusaCart(
        String id,
        String region_id,
        String currency_code,
        String email,
        MedusaAddress shipping_address,
        List<LineItem> items,
        List<ShippingMethod> shipping_methods,
        PaymentCollection payment_collection,
        BigDecimal item_total,
        BigDecimal shipping_total,
        BigDecimal tax_total,
        BigDecimal total) {

    public int itemCount() {
        return items == null ? 0 : items.stream().mapToInt(LineItem::quantity).sum();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LineItem(
            String id,
            String title,
            String thumbnail,
            String product_id,
            String variant_id,
            String variant_title,
            int quantity,
            BigDecimal unit_price,
            Product product,
            Map<String, Object> metadata) {

        /**
         * Medusa's line item "subtotal" is a computed field that's only included in the
         * response if explicitly requested via a "fields" query param - simpler to just
         * compute it here from unit_price * quantity, which is always present.
         */
        public BigDecimal subtotal() {
            return unit_price == null ? BigDecimal.ZERO : unit_price.multiply(BigDecimal.valueOf(quantity));
        }

        /**
         * A Trikot's Rückennummer/Name (see MedusaProduct.Variant.needsPersonalization() and
         * StorefrontController.addToCart) - null for a line item with no such metadata.
         */
        public String personalizationLabel() {
            if (metadata == null) {
                return null;
            }
            Object number = metadata.get("rueckennummer");
            Object name = metadata.get("rueckenname");
            if (number == null && name == null) {
                return null;
            }
            return "Nr. " + (number != null ? number : "?") + " – " + (name != null ? name : "?");
        }

        /**
         * This item's Rückennummer, as individual digit characters (e.g. "27" -> ["2", "7"]) -
         * for rendering the same per-digit overlay images as the product detail page
         * (see shop.js/product-detail.html) over the cart's own preview image, via
         * cart.html's th:each - Thymeleaf has no built-in "iterate a String's characters".
         * Empty (not null) if unset, so th:each/#lists.isEmpty() on the caller side just works.
         */
        public List<String> personalizationDigits() {
            Object number = metadata != null ? metadata.get("rueckennummer") : null;
            if (number == null) {
                return List.of();
            }
            return String.valueOf(number).chars()
                    .filter(Character::isDigit)
                    .mapToObj(c -> String.valueOf((char) c))
                    .limit(2)
                    .toList();
        }

        /** This item's Rückenname, as plain text (unlike personalizationLabel()'s combined
         * "Nr. X – Name" line) - for the cart's own live-overlay rendering, see cart.html. */
        public String personalizationName() {
            Object name = metadata != null ? metadata.get("rueckenname") : null;
            return name != null ? String.valueOf(name) : null;
        }

        /**
         * The selected variant's own, genuinely exclusive image (e.g. a Trikot's back print -
         * see MedusaProduct.variantOnlyImageUrls(), the same method the product detail
         * page/shop.js use to decide this), if it has one. Deliberately NOT variant.imageUrls()
         * directly: that includes the variant's thumbnail/images as Medusa returns them, which
         * (confirmed Medusa 2.18.0 bug, see MedusaStoreClient.getProduct()) always also carries
         * the product's own generic front image - variantOnlyImageUrls() is what actually filters
         * that back out.
         *
         * <p>Takes the already-resolved product (see StorefrontController.addCartProductDetails()
         * / "cartProducts" in cart.html) to look up the matching variant - no extra Medusa call
         * needed, that product is already fetched there anyway (for the quantity cap), via the
         * same getProduct() that already requests each variant's own images.
         */
        private Optional<String> ownVariantImage(MedusaProduct product) {
            if (product == null || product.variants() == null) {
                return Optional.empty();
            }
            return product.variants().stream()
                    .filter(variant -> variant.id() != null && variant.id().equals(variant_id))
                    .findFirst()
                    .map(product::variantOnlyImageUrls)
                    .filter(urls -> !urls.isEmpty())
                    .map(urls -> urls.get(0));
        }

        /**
         * The image to show for this line item in the cart - ownVariantImage() above ONLY if
         * this item was actually personalized (personalizationLabel() != null), otherwise the
         * regular thumbnail/general product image, exactly as before this existed. Deliberately
         * NOT "use the variant's own image whenever it has one" - e.g. a Trikot's "Spezial
         * Flock" variant may have its own image too, but the cart should still show the regular
         * front view for that one, only a genuinely personalized item gets its own back print.
         */
        public String previewImageUrl(MedusaProduct product) {
            if (personalizationLabel() != null) {
                Optional<String> ownImage = ownVariantImage(product);
                if (ownImage.isPresent()) {
                    return ownImage.get();
                }
            }
            if (thumbnail != null && !thumbnail.isBlank()) {
                return thumbnail;
            }
            return product != null ? product.imageForCard() : null;
        }

        /**
         * Whether previewImageUrl() above is actually showing this item's own personalized
         * variant image (not some generic fallback) - i.e. whether cart.html should additionally
         * overlay the live Rückennummer/Name on top of it, exactly like the product detail page
         * does for its own matching thumbnail (see shop.js's personalizationImageUrl/
         * setActivePhoto()). False for a personalized item whose variant doesn't (yet) have its
         * own image set up in Medusa either - the overlay would otherwise sit on top of the
         * unrelated regular front view, which is wrong (see previewImageUrl()'s own javadoc).
         */
        public boolean showsPersonalizedImage(MedusaProduct product) {
            return personalizationLabel() != null && ownVariantImage(product).isPresent();
        }

        /**
         * Which Medusa Shipping Profile this item's product belongs to - products with
         * different profiles (e.g. a "pickup only" festival item vs. a regular mailed one)
         * need their own, separate shipping method selection - see CheckoutController.
         */
        public String shippingProfileId() {
            return product != null && product.shipping_profile() != null ? product.shipping_profile().id() : null;
        }

        public String shippingProfileName() {
            return product != null && product.shipping_profile() != null ? product.shipping_profile().name() : null;
        }
    }

    /** Only carries the one relation (shipping_profile) this app actually needs from the product. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Product(ShippingProfile shipping_profile) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ShippingProfile(String id, String name) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ShippingMethod(String id, String shipping_option_id, String name, BigDecimal amount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PaymentCollection(String id, List<PaymentSession> payment_sessions) {

        public PaymentSession sessionFor(String providerId) {
            if (payment_sessions == null) {
                return null;
            }
            return payment_sessions.stream()
                    .filter(s -> providerId.equals(s.provider_id()))
                    .findFirst()
                    .orElse(null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PaymentSession(String id, String provider_id, String status, Map<String, Object> data) {

        /**
         * Stripe's full raw PaymentIntent object ends up verbatim in this session's "data" -
         * client_secret is what Stripe.js needs client-side to render/confirm the Payment
         * Element (see goa_webapp_shop_admin's payment-stripe integration).
         */
        public String clientSecret() {
            Object value = data != null ? data.get("client_secret") : null;
            return value instanceof String s ? s : null;
        }
    }

    public boolean hasShippingAddress() {
        return shipping_address != null
                && shipping_address.address_1() != null
                && !shipping_address.address_1().isBlank();
    }
}
