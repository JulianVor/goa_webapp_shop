package de.goafestival.shop.service.medusa.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.HashSet;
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
     * This product's gallery images that should always show regardless of which variant is
     * selected (e.g. a Trikot's front view) - every image EXCEPT the first/rank-0 one is
     * excluded here as soon as some variant claims it as its own (see Variant.imageUrls()), so
     * it instead only shows while that variant is selected - see variantOnlyImageUrls() and
     * product-detail.html/shop.js's updateGallery().
     *
     * <p>The first/rank-0 image is deliberately NEVER excluded, even if a variant's own images
     * claim it too - the Medusa Admin only lets you assign a variant its own image by picking
     * from images ALREADY in this general gallery (confirmed: there's no way in the Admin UI to
     * give a variant an image that isn't also part of the product's own Media first), so without
     * this exception, EVERY variant-exclusive image would end up excluded from here and nothing
     * would ever show as "this variant's own extra image" - defeating the whole feature.
     * Additionally, Medusa's variants.images relation has a confirmed bug (checked directly
     * against the product_variant_product_image table on 2.18.0: no pivot row for it at all)
     * where a variant's own images ALWAYS also include the product's first/rank-0 image no
     * matter which variant you ask for, independent of product.thumbnail - so that one specific
     * image can never be reliably told apart from a genuine claim on it anyway. In practice this
     * just means: put the one image that should always show no matter what (e.g. "Vorderseite")
     * first in the product's own Media order: everything else can freely be handed to one or
     * more variants to make it theirs alone.
     */
    public List<Image> genericImages() {
        if (images == null) {
            return List.of();
        }
        if (variants == null || images.isEmpty()) {
            return images;
        }
        String immuneUrl = images.get(0).url();
        Set<String> variantClaimedUrls = new HashSet<>();
        for (Variant variant : variants) {
            variantClaimedUrls.addAll(variant.imageUrls());
        }
        return images.stream()
                .filter(image -> image.url().equals(immuneUrl) || !variantClaimedUrls.contains(image.url()))
                .toList();
    }

    /**
     * A variant's own image(s) (see Variant.imageUrls()) that AREN'T already shown via
     * genericImages() - i.e. only the ones genuinely exclusive to this variant, to add on top of
     * the general gallery while this variant is selected - see product-detail.html/shop.js's
     * updateGallery(). A variant with no own images at all (the common case) just gets an empty
     * list here - zero behavior change for every product that doesn't set this up.
     */
    public List<String> variantOnlyImageUrls(Variant variant) {
        Set<String> genericUrls = genericImages().stream().map(Image::url).collect(Collectors.toSet());
        return variant.imageUrls().stream().filter(url -> !genericUrls.contains(url)).toList();
    }

    /**
     * Whether this product could ever show more than one image on its detail page, across
     * every variant - NOT just "does genericImages() have more than one", which for a
     * multi-option product (no pre-selected variant, see defaultVariant()) would otherwise make
     * product-detail.html render its thumbnail strip hidden before any variant is picked, only
     * for shop.js to un-hide it right after once one with its own image is chosen - a confusing
     * flicker instead of the strip just staying put throughout (shop.js's own updateGallery()
     * applies this same "could ever" rule client-side, for exactly this reason).
     */
    public boolean canShowMultipleImages() {
        if (genericImages().size() > 1) {
            return true;
        }
        return variants != null && variants.stream().anyMatch(variant -> !variantOnlyImageUrls(variant).isEmpty());
    }

    /**
     * The variant pre-selected the moment the product page loads, before any customer
     * interaction:
     * <ul>
     *   <li>a single-option product with exactly one variant total (single=true in
     *       product-detail.html's own th:with) - that one variant.</li>
     *   <li>anything else - including a multi-option product (e.g. Trikot: Größe + Ausführung) -
     *       has NO default selection at all in product-detail.html's markup (none of a
     *       multi-option picker's choice-groups start pre-checked on any value either), so
     *       there's nothing to resolve here. A multi-option product USED to pre-check each
     *       group's own first-ranked value and resolve the matching combination here - dropped
     *       because some browsers (confirmed: Firefox) restore a radio's checked state from a
     *       previous visit to the same URL on a plain reload independently of the page's own
     *       markup, which could then disagree with whatever this method decided to pre-render as
     *       the initial photo - visible as the photo "jumping" to another image right after
     *       load, with no reliable way to prevent that restoration from this end. Requiring an
     *       actual customer pick removes the mismatch entirely instead of chasing it.</li>
     * </ul>
     */
    public Variant defaultVariant() {
        if (variants == null || variants.isEmpty()) {
            return null;
        }
        return variants.size() == 1 && (options == null || options.size() <= 1) ? variants.get(0) : null;
    }

    /**
     * The photo product-detail.html renders for its main image on first load - the pre-selected
     * defaultVariant()'s own exclusive image if it has one (see its own javadoc for when that
     * applies - never for a multi-option product), otherwise the general gallery's own first
     * image, otherwise just the product's thumbnail.
     */
    public String initialCoverImageUrl() {
        Variant defaultVariant = defaultVariant();
        if (defaultVariant != null) {
            List<String> ownImages = variantOnlyImageUrls(defaultVariant);
            if (!ownImages.isEmpty()) {
                return ownImages.get(0);
            }
        }
        List<Image> generic = genericImages();
        if (!generic.isEmpty()) {
            return generic.get(0).url();
        }
        return thumbnail;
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

    /**
     * Pre-fills a personalizable variant's Rückennummer/Name fields with a suggested default
     * (e.g. this Trikot's "27"/"Heimfeld") that the customer can still freely change before
     * adding to cart - same deliberate plain-metadata choice as material()/manufacturer() above:
     * set per product in the Medusa Admin's "Metadata" section as
     * {"default_rueckennummer": "27", "default_rueckenname": "Heimfeld"}. Blank/missing on
     * either key just leaves that one field empty, as before this existed - no effect on a
     * product that doesn't set it.
     */
    public String defaultRueckennummer() {
        return metadataAsString("default_rueckennummer");
    }

    public String defaultRueckenname() {
        return metadataAsString("default_rueckenname");
    }

    /** Like material()/manufacturer() above, but also accepts a bare JSON number (e.g. an admin
     * typing 27 instead of "27" for default_rueckennummer) - everywhere else metadata is read
     * as text, but a Rückennummer is the one case an admin would plausibly type as a number. */
    private String metadataAsString(String key) {
        if (metadata == null) {
            return null;
        }
        Object raw = metadata.get(key);
        if (raw instanceof String value && !value.isBlank()) {
            return value;
        }
        if (raw instanceof Number number) {
            return String.valueOf(number);
        }
        return null;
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
