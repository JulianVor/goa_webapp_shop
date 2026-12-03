package de.goafestival.shop.service.medusa.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@JsonIgnoreProperties(ignoreUnknown = true)
public record MedusaProduct(
        String id,
        String title,
        String subtitle,
        String description,
        String thumbnail,
        List<Image> images,
        List<Variant> variants,
        List<Option> options,
        Map<String, Object> metadata) {

    private static final DateTimeFormatter PREORDER_DEADLINE_FORMAT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy 'um' HH:mm 'Uhr'", Locale.GERMANY);

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Image(String url) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Option(String title, List<Value> values) {

        /**
         * One of this option's possible values, as configured product-wide in the Medusa Admin
         * (Products → Options) - NOT scoped to what a specific variant actually uses, that's
         * MedusaProduct.valuesForOption()'s job. rank is the admin's own drag-to-reorder order
         * (e.g. S/M/L/XL/2XL/3XL) - null for values created before Medusa 2.16.0 added it.
         */
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Value(String value, Integer rank) {
        }
    }

    public String imageForCard() {
        if (thumbnail != null && !thumbnail.isBlank()) return thumbnail;
        return images == null || images.isEmpty() ? null : images.get(0).url();
    }

    /** The product's second gallery image, shown on hover over its card - null if it has none. */
    public String secondImageForCard() {
        return images != null && images.size() > 1 ? images.get(1).url() : null;
    }

    public String variantLabel() {
        return options != null && options.size() == 1 && options.get(0).title() != null
                ? options.get(0).title() : "Variante";
    }

    /**
     * Whether at least one variant needs a Rückennummer/Name (e.g. a Trikot's "Personalisierte
     * Nummer / Name" option value) - for the "Personalisierbar" badge on the product overview.
     * A pure size option never triggers this (see Variant.needsPersonalization()).
     */
    public boolean isPersonalizable() {
        return variants != null && variants.stream().anyMatch(Variant::needsPersonalization);
    }

    /**
     * A variant's own image(s) (see Variant.imageUrls()) that AREN'T already part of this
     * product's general gallery - i.e. only the ones genuinely exclusive to this variant (e.g.
     * a Trikot combination's own back print), to add on top of the general gallery (which is
     * always shown as-is, see product-detail.html/shop.js's updateGallery()) while this variant
     * is selected. Deliberately NOT "does some variant claim this URL, so exclude it from the
     * general gallery" (the inverse direction) - Medusa's variants.images relation has a
     * confirmed bug (checked directly against the product_variant_product_image table: verified
     * on 2.18.0, no pivot row for it at all) where a variant's own images ALWAYS also include
     * the product's first/rank-0 gallery image, whichever variant you ask for, independent of
     * product.thumbnail. Filtering that direction would wrongly treat that shared image as
     * "claimed" by every variant and hide it from the general gallery entirely. Comparing
     * against the general gallery instead is immune to that: the phantom image is by
     * definition already in there, so it's correctly filtered out here and still shows via the
     * (unfiltered) general gallery. A variant with no own images at all (the common case) just
     * gets an empty list here - zero behavior change for every product that doesn't set this up.
     */
    public List<String> variantOnlyImageUrls(Variant variant) {
        if (images == null) {
            return variant.imageUrls();
        }
        Set<String> generalUrls = images.stream().map(Image::url).collect(Collectors.toSet());
        return variant.imageUrls().stream().filter(url -> !generalUrls.contains(url)).toList();
    }

    /**
     * Distinct values this product's variants use for one option, ordered the same way the
     * Medusa Admin's own "Options" page orders them (Größe → S/M/L/XL/2XL/3XL's drag-to-reorder
     * rank, see Option.Value) rather than whatever order variants happen to be returned in -
     * used to render one choice-group per option when a product has more than one (see
     * product-detail.html's two-option branch). A product with only one option keeps the
     * existing flat per-variant choice list instead, since that's unambiguous already and has
     * no combination to resolve. Still only the values actually used by some variant of THIS
     * product (e.g. a "3XL" defined on the option but never turned into a variant here stays
     * hidden) - rankByValue(optionTitle) only supplies the sort order, not the value set.
     */
    public List<String> valuesForOption(String optionTitle) {
        if (variants == null) {
            return List.of();
        }
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (Variant variant : variants) {
            if (variant.options() == null) {
                continue;
            }
            for (Variant.OptionValue optionValue : variant.options()) {
                if (optionValue.option() != null && optionTitle.equals(optionValue.option().title())) {
                    values.add(optionValue.value());
                }
            }
        }
        Map<String, Integer> rankByValue = rankByValue(optionTitle);
        return values.stream()
                .sorted(Comparator.comparing(value -> rankByValue.getOrDefault(value, Integer.MAX_VALUE)))
                .toList();
    }

    /** rank (Medusa Admin's drag-to-reorder order) by value, for the one option named optionTitle. */
    private Map<String, Integer> rankByValue(String optionTitle) {
        if (options == null) {
            return Map.of();
        }
        for (Option option : options) {
            if (optionTitle.equals(option.title()) && option.values() != null) {
                Map<String, Integer> byValue = new LinkedHashMap<>();
                for (Option.Value value : option.values()) {
                    byValue.put(value.value(), value.rank() != null ? value.rank() : Integer.MAX_VALUE);
                }
                return byValue;
            }
        }
        return Map.of();
    }

    public boolean isSoldOut() {
        return variants != null && !variants.isEmpty() && variants.stream().allMatch(Variant::isSoldOut);
    }

    /**
     * The exact option value an admin must set in the Medusa Admin (on a product's "Ausführung"
     * option, or whatever it's named) for a variant to be treated as needing personalization -
     * see Variant.needsPersonalization(). Matched case-insensitively, but otherwise literal -
     * same deliberate "admin types this exact convention into Medusa" pattern as e.g. the
     * "pickup_only"/"preorder" product metadata flags.
     */
    public static final String PERSONALIZATION_OPTION_VALUE = "Personalisierte Nummer / Name";

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Variant(String id, String title, String sku, CalculatedPrice calculated_price,
                           Integer inventory_quantity, Boolean allow_backorder, List<OptionValue> options,
                           String thumbnail, List<Image> images) {

        /**
         * This variant's own image(s), as plain URLs (Admin: open the variant, "Media" section)
         * distinct from the product's general gallery (see MedusaProduct.genericImages()) -
         * e.g. each Trikot Größe × Ausführung combination can show its own back print. Empty if
         * this variant has none, in which case the storefront just shows the product's own
         * gallery images instead (see shop.js updateGallery()) - zero behavior change for every
         * product that doesn't set this up. Thumbnail first (if set), then the rest, de-duplicated.
         */
        public List<String> imageUrls() {
            LinkedHashSet<String> urls = new LinkedHashSet<>();
            if (thumbnail != null && !thumbnail.isBlank()) {
                urls.add(thumbnail);
            }
            if (images != null) {
                for (Image image : images) {
                    urls.add(image.url());
                }
            }
            return List.copyOf(urls);
        }

        /** option is which product Option (e.g. "Größe") this value belongs to - needed to tell
         * two options' values apart (see MedusaProduct.valuesForOption()/optionValuesByTitle()
         * below), not just whether some value matches the personalization convention. */
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record OptionValue(String value, Option option) {
        }

        /**
         * Whether the storefront must collect a Rückennummer/Name for this variant (e.g. a
         * Trikot's "Personalisierte Nummer / Name" option value) before it can be added to the
         * cart - see PERSONALIZATION_OPTION_VALUE. Deliberately not modeled as its own Medusa
         * field: it's just whichever of a variant's option values matches that convention.
         */
        public boolean needsPersonalization() {
            return options != null && options.stream()
                    .anyMatch(value -> PERSONALIZATION_OPTION_VALUE.equalsIgnoreCase(value.value()));
        }

        /**
         * This variant's option values keyed by option title (e.g. {"Größe":"M","Ausführung":
         * "Spezial Flock"}) - serialized to JSON for product-detail.html's two-option variant
         * picker (see StorefrontController.productDetail()) so client-side JS can resolve which
         * variant matches the customer's current Größe+Ausführung selection without a
         * server round-trip per combination.
         */
        public Map<String, String> optionValuesByTitle() {
            Map<String, String> byTitle = new LinkedHashMap<>();
            if (options != null) {
                for (OptionValue optionValue : options) {
                    if (optionValue.option() != null && optionValue.option().title() != null) {
                        byTitle.put(optionValue.option().title(), optionValue.value());
                    }
                }
            }
            return byTitle;
        }

        /**
         * Null (not zero) means "not stock-managed for this variant" (Medusa only sets this
         * field for variants with manage_inventory=true - see MedusaStoreClient's
         * "+variants.inventory_quantity" field request) - i.e. unlimited, nothing to warn
         * about. Distinct from an actual 0, which does mean sold out - unless backorders are
         * allowed, in which case 0 (or even negative - already-placed backorders) is normal,
         * expected, and still orderable, so no stock hint is shown at all.
         */
        public boolean isLowStock() {
            return !Boolean.TRUE.equals(allow_backorder) && inventory_quantity != null && inventory_quantity <= 5;
        }

        public boolean isSoldOut() {
            return !Boolean.TRUE.equals(allow_backorder) && inventory_quantity != null && inventory_quantity <= 0;
        }

        public boolean hasDisplayTitle() {
            return title != null && !title.isBlank() && !"Default option value".equalsIgnoreCase(title)
                    && !"Default variant".equalsIgnoreCase(title);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CalculatedPrice(
            BigDecimal calculated_amount,
            BigDecimal original_amount,
            Boolean is_calculated_price_price_list,
            String currency_code) {
    }

    /** Use orderable variants for the advertised price while any are available. */
    public CalculatedPrice lowestPrice() {
        Variant variant = lowestPricedVariant();
        return variant != null ? variant.calculated_price() : null;
    }

    /**
     * The variant lowestPrice() advertises - exposed separately (not just its price) because
     * computing a legally safe "is this really on sale, and since when" (see PriceHistoryService)
     * needs the variant's id, not just its current price.
     */
    public Variant lowestPricedVariant() {
        if (variants == null) {
            return null;
        }
        boolean soldOut = isSoldOut();
        return variants.stream()
                .filter(variant -> soldOut || !variant.isSoldOut())
                .filter(variant -> variant.calculated_price() != null && variant.calculated_price().calculated_amount() != null)
                .min((a, b) -> a.calculated_price().calculated_amount().compareTo(b.calculated_price().calculated_amount()))
                .orElse(null);
    }

    public boolean hasPriceRange() {
        CalculatedPrice lowest = lowestPrice();
        if (lowest == null) return false;
        boolean soldOut = isSoldOut();
        return variants.stream()
                .filter(variant -> soldOut || !variant.isSoldOut())
                .map(Variant::calculated_price)
                .anyMatch(price -> price != null && price.calculated_amount() != null
                        && price.calculated_amount().compareTo(lowest.calculated_amount()) > 0);
    }

    /**
     * Preorder config lives in Medusa's plain product metadata, not a dedicated field or
     * custom module - this is deliberately configuration, not a schema change, so admins set
     * it per product from the ordinary Admin Dashboard "Metadata" section:
     *   {"preorder": true, "preorder_deadline": "2027-06-01T00:00:00+02:00", "pickup_only": true}
     * A product missing this, or with "preorder" not exactly true, is treated as a normal,
     * always-available stock item - this feature never affects the shop's other products.
     */
    public boolean isPreorder() {
        return metadata != null && Boolean.TRUE.equals(metadata.get("preorder"));
    }

    public boolean isPickupOnly() {
        return metadata != null && Boolean.TRUE.equals(metadata.get("pickup_only"));
    }

    /** Null if not a preorder product, or the configured deadline is missing/unparseable. */
    public OffsetDateTime preorderDeadline() {
        if (metadata == null) {
            return null;
        }
        Object raw = metadata.get("preorder_deadline");
        if (!(raw instanceof String value) || value.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public String preorderDeadlineFormatted() {
        OffsetDateTime deadline = preorderDeadline();
        return deadline != null ? deadline.format(PREORDER_DEADLINE_FORMAT) : null;
    }

    /**
     * Past its preorder deadline - the storefront hides such products entirely (see
     * StorefrontController) rather than just disabling ordering, so the cutoff also acts as
     * a hard "unpublish" date admins don't have to remember to action manually. A product
     * with a deadline that fails to parse is treated as NOT expired (fail open towards still
     * showing it, rather than silently hiding a product over a typo'd date).
     */
    public boolean isPreorderExpired() {
        if (!isPreorder()) {
            return false;
        }
        OffsetDateTime deadline = preorderDeadline();
        return deadline != null && OffsetDateTime.now().isAfter(deadline);
    }

    /**
     * GPSR/product-safety-adjacent info (material composition, manufacturer) - also plain
     * product metadata, same deliberate choice as isPreorder() above: admins set it per
     * product's "Metadata" section in the Medusa Admin Dashboard, nothing to configure here.
     */
    public String material() {
        Object raw = metadata == null ? null : metadata.get("material");
        return raw instanceof String value && !value.isBlank() ? value : null;
    }

    public String manufacturer() {
        Object raw = metadata == null ? null : metadata.get("manufacturer");
        return raw instanceof String value && !value.isBlank() ? value : null;
    }

    private OffsetDateTime metadataDate(String key) {
        Object raw = metadata == null ? null : metadata.get(key);
        if (!(raw instanceof String value) || value.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** A concrete pickup window ("pickup_start"/"pickup_end" metadata), shown instead of just the badge. */
    public String pickupPeriodFormatted() {
        OffsetDateTime start = metadataDate("pickup_start");
        OffsetDateTime end = metadataDate("pickup_end");
        DateTimeFormatter dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMANY);
        if (start != null && end != null) {
            return start.format(dateFormat) + " – " + end.format(dateFormat);
        }
        if (start != null) {
            return "ab " + start.format(dateFormat);
        }
        if (end != null) {
            return "bis " + end.format(dateFormat);
        }
        return null;
    }
}
