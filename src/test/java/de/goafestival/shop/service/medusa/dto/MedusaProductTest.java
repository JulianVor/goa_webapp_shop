package de.goafestival.shop.service.medusa.dto;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MedusaProductTest {

    @Test
    void advertisedPriceRangeOnlyIncludesOrderableSizes() {
        var product = shirt(size("S", "10", 0, false), size("M", "15", 2, false), size("L", "18", 0, true));

        assertEquals(new BigDecimal("15"), product.lowestPrice().calculated_amount());
        assertTrue(product.hasPriceRange());
        assertFalse(product.isSoldOut());
    }

    @Test
    void aSoldOutShirtStillShowsItsPrice() {
        var product = shirt(size("S", "15", 0, false), size("M", "15.00", 0, false));

        assertTrue(product.isSoldOut());
        assertEquals(new BigDecimal("15"), product.lowestPrice().calculated_amount());
        assertFalse(product.hasPriceRange());
    }

    private MedusaProduct shirt(MedusaProduct.Variant... sizes) {
        return new MedusaProduct("shirt", "Shirt", null, null, null, List.of(), List.of(sizes), List.of(), null);
    }

    private MedusaProduct.Variant size(String title, String amount, int quantity, boolean backorders) {
        var price = new MedusaProduct.CalculatedPrice(new BigDecimal(amount), null, false, "eur");
        return new MedusaProduct.Variant(title, title, null, price, quantity, backorders, List.of(), null, List.of());
    }

    @Test
    void onlyTheExactPersonalizationOptionValueTriggersPersonalization() {
        var personalized = variantWithOption("Personalisierte Nummer / Name");
        var specialFlock = variantWithOption("Spezial Flock");
        var plain = new MedusaProduct.Variant("v3", "M", null, null, null, null, List.of(), null, List.of());

        assertTrue(personalized.needsPersonalization());
        assertFalse(specialFlock.needsPersonalization());
        assertFalse(plain.needsPersonalization());
    }

    @Test
    void isPersonalizableOnlyWhenAVariantNeedsTextPersonalization() {
        var plainShirt = shirt(size("S", "10", 2, false), size("M", "10", 2, false));
        assertFalse(plainShirt.isPersonalizable());

        var trikot = new MedusaProduct("trikot", "Trikot", null, null, null, List.of(),
                List.of(variantWithOption("Spezial Flock"), variantWithOption("Personalisierte Nummer / Name")),
                List.of(), null);
        assertTrue(trikot.isPersonalizable());

        var onlySpecialFlock = new MedusaProduct("trikot2", "Trikot", null, null, null, List.of(),
                List.of(variantWithOption("Spezial Flock")), List.of(), null);
        assertFalse(onlySpecialFlock.isPersonalizable());
    }

    @Test
    void imageUrlsPutsThumbnailFirstThenImagesDeduplicated() {
        var withThumbnail = new MedusaProduct.Variant("v1", "M", null, null, null, null, List.of(),
                "https://example.com/thumb.png", List.of(new MedusaProduct.Image("https://example.com/thumb.png"),
                        new MedusaProduct.Image("https://example.com/other.png")));
        var withOnlyImages = new MedusaProduct.Variant("v2", "M", null, null, null, null, List.of(),
                null, List.of(new MedusaProduct.Image("https://example.com/first.png")));
        var withNeither = new MedusaProduct.Variant("v3", "M", null, null, null, null, List.of(), null, List.of());

        assertEquals(List.of("https://example.com/thumb.png", "https://example.com/other.png"), withThumbnail.imageUrls());
        assertEquals(List.of("https://example.com/first.png"), withOnlyImages.imageUrls());
        assertEquals(List.of(), withNeither.imageUrls());
    }

    /**
     * The real-world scenario this whole feature is for: the Medusa Admin only lets you give a
     * variant its own image by picking one already in the product's general gallery (confirmed -
     * there's no way to upload an image directly into a variant's own Media that isn't also
     * already part of the product's), so a variant-exclusive back print (here: "back.png") is
     * necessarily ALSO part of product.images(). genericImages() must still correctly exclude it
     * from the always-shown set once a variant claims it, and variantOnlyImageUrls() must still
     * surface it for that variant.
     */
    @Test
    void genericImagesExcludesAnImageClaimedByAVariantExceptTheFirstOne() {
        var front = new MedusaProduct.Image("https://example.com/front.png");
        var back = new MedusaProduct.Image("https://example.com/back.png");
        var variantM = new MedusaProduct.Variant("v1", "M", null, null, null, null, List.of(), null,
                List.of(front, back));
        var variantL = new MedusaProduct.Variant("v2", "L", null, null, null, null, List.of(), null, List.of(front));
        var product = new MedusaProduct("trikot", "Trikot", null, null, null,
                List.of(front, back), List.of(variantM, variantL), List.of(), null);

        assertEquals(List.of(front), product.genericImages());
        assertEquals(List.of("https://example.com/back.png"), product.variantOnlyImageUrls(variantM));
        assertEquals(List.of(), product.variantOnlyImageUrls(variantL));
    }

    /**
     * Medusa's variants.images relation has a confirmed bug (verified on 2.18.0 directly
     * against the product_variant_product_image table): a variant's own images ALWAYS also
     * include the product's first/rank-0 gallery image, even with zero real link rows for it,
     * for every variant - which would make genericImages() exclude that image from the
     * always-shown gallery entirely if it weren't specially exempted (see its javadoc).
     */
    @Test
    void genericImagesNeverExcludesTheFirstImageEvenIfEveryVariantClaimsIt() {
        var front = new MedusaProduct.Image("https://example.com/front.png");
        var variantWithPhantomImage = new MedusaProduct.Variant("v1", "M", null, null, null, null, List.of(), null,
                List.of(front));
        var product = new MedusaProduct("trikot", "Trikot", null, null, null,
                List.of(front), List.of(variantWithPhantomImage), List.of(), null);

        assertEquals(List.of(front), product.genericImages());
        assertEquals(List.of(), product.variantOnlyImageUrls(variantWithPhantomImage));
    }

    @Test
    void genericImagesKeepsEveryImageSharedByAllVariantsNotJustTheFirstOne() {
        // The real case this guards (seen live on the Trikot): a SECOND genuinely unassigned
        // example image also ended up excluded, because the original implementation only ever
        // exempted images.get(0) from exclusion - too narrow if Medusa's own bug (see
        // isExclusiveToSomeVariants()'s javadoc) duplicates more than just the very first image
        // into every variant. Any image EVERY variant's own images include - not just the first
        // one - must stay in the general gallery; only ones exclusive to a SUBSET don't.
        var front = new MedusaProduct.Image("https://example.com/front.png");
        var example = new MedusaProduct.Image("https://example.com/example.png");
        var ohneFlockBack = new MedusaProduct.Image("https://example.com/ohne-flock-back.png");
        var v1 = new MedusaProduct.Variant("v1", "S", null, null, null, null, List.of(), null,
                List.of(front, example, ohneFlockBack));
        var v2 = new MedusaProduct.Variant("v2", "M", null, null, null, null, List.of(), null,
                List.of(front, example));
        var v3 = new MedusaProduct.Variant("v3", "L", null, null, null, null, List.of(), null,
                List.of(front, example));
        var product = new MedusaProduct("trikot", "Trikot", null, null, null,
                List.of(front, example, ohneFlockBack), List.of(v1, v2, v3), List.of(), null);

        assertEquals(List.of(front, example), product.genericImages());
        assertEquals(List.of("https://example.com/ohne-flock-back.png"), product.variantOnlyImageUrls(v1));
        assertEquals(List.of(), product.variantOnlyImageUrls(v2));
    }

    @Test
    void variantOnlyImageUrlsIsEmptyWhenTheVariantHasNoOwnImageAtAll() {
        var noOwnImages = shirt(size("S", "10", 2, false), size("M", "10", 2, false));
        var front = new MedusaProduct.Image("https://example.com/front.png");
        var withImages = new MedusaProduct("shirt", "Shirt", null, null, null, List.of(front),
                noOwnImages.variants(), List.of(), null);

        assertEquals(List.of(), withImages.variantOnlyImageUrls(withImages.variants().get(0)));
    }

    @Test
    void genericImagesKeepsFullListWhenNoVariantHasAnyOwnImage() {
        var noOwnImages = shirt(size("S", "10", 2, false), size("M", "10", 2, false));
        var front = new MedusaProduct.Image("https://example.com/front.png");
        var withImages = new MedusaProduct("shirt", "Shirt", null, null, null, List.of(front),
                noOwnImages.variants(), List.of(), null);

        assertEquals(List.of(front), withImages.genericImages());
    }

    private MedusaProduct.Variant variantWithOption(String optionValue) {
        return new MedusaProduct.Variant("v", "M / " + optionValue, null, null, null, null,
                List.of(new MedusaProduct.Variant.OptionValue(optionValue, null)), null, List.of());
    }

    @Test
    void valuesForOptionFallsBackToFirstSeenOrderWithoutAdminRanks() {
        MedusaProduct.Option groesse = new MedusaProduct.Option("Größe", null);
        MedusaProduct.Option ausfuehrung = new MedusaProduct.Option("Ausführung", null);
        MedusaProduct.Variant v1 = twoOptionVariant("v1", groesse, "M", ausfuehrung, "Spezial Flock");
        MedusaProduct.Variant v2 = twoOptionVariant("v2", groesse, "L", ausfuehrung, "Spezial Flock");
        MedusaProduct.Variant v3 = twoOptionVariant("v3", groesse, "M", ausfuehrung, "Personalisierte Nummer / Name");
        var product = new MedusaProduct("trikot", "Trikot", null, null, null, List.of(), List.of(v1, v2, v3),
                List.of(groesse, ausfuehrung), null);

        assertEquals(List.of("M", "L"), product.valuesForOption("Größe"));
        assertEquals(List.of("Spezial Flock", "Personalisierte Nummer / Name"), product.valuesForOption("Ausführung"));
    }

    @Test
    void valuesForOptionOrdersByTheAdminsOwnRankNotVariantEncounterOrder() {
        // Variants are encountered in "L, S, M" order, but the admin's drag-to-reorder rank
        // (Products -> Options) says S < M < L - the storefront must follow the rank, not
        // whichever order happens to come back from Medusa for the variants themselves.
        MedusaProduct.Option groesse = new MedusaProduct.Option("Größe", List.of(
                new MedusaProduct.Option.Value("S", 0),
                new MedusaProduct.Option.Value("M", 1),
                new MedusaProduct.Option.Value("L", 2),
                new MedusaProduct.Option.Value("XL", 3)));
        MedusaProduct.Variant vL = variantWithSizeOption(groesse, "L");
        MedusaProduct.Variant vS = variantWithSizeOption(groesse, "S");
        MedusaProduct.Variant vM = variantWithSizeOption(groesse, "M");
        var product = new MedusaProduct("shirt", "Shirt", null, null, null, List.of(),
                List.of(vL, vS, vM), List.of(groesse), null);

        assertEquals(List.of("S", "M", "L"), product.valuesForOption("Größe"));
    }

    private MedusaProduct.Variant variantWithSizeOption(MedusaProduct.Option option, String value) {
        return new MedusaProduct.Variant(value, value, null, null, null, null,
                List.of(new MedusaProduct.Variant.OptionValue(value, option)), null, List.of());
    }

    @Test
    void optionValuesByTitleKeysEachValueByItsOwnOption() {
        MedusaProduct.Option groesse = new MedusaProduct.Option("Größe", null);
        MedusaProduct.Option ausfuehrung = new MedusaProduct.Option("Ausführung", null);
        MedusaProduct.Variant variant = twoOptionVariant("v1", groesse, "M", ausfuehrung, "Spezial Flock");

        assertEquals(Map.of("Größe", "M", "Ausführung", "Spezial Flock"), variant.optionValuesByTitle());
    }

    private MedusaProduct.Variant twoOptionVariant(String id, MedusaProduct.Option option1, String value1,
                                                     MedusaProduct.Option option2, String value2) {
        return new MedusaProduct.Variant(id, value1 + " / " + value2, null, null, null, null,
                List.of(new MedusaProduct.Variant.OptionValue(value1, option1),
                        new MedusaProduct.Variant.OptionValue(value2, option2)), null, List.of());
    }

    private MedusaProduct.Variant twoOptionVariant(String id, MedusaProduct.Option option1, String value1,
                                                     MedusaProduct.Option option2, String value2,
                                                     MedusaProduct.Image... ownImages) {
        return new MedusaProduct.Variant(id, value1 + " / " + value2, null, null, null, null,
                List.of(new MedusaProduct.Variant.OptionValue(value1, option1),
                        new MedusaProduct.Variant.OptionValue(value2, option2)), null, List.of(ownImages));
    }

    @Test
    void defaultVariantIsNullForAMultiOptionProduct() {
        // Deliberately no pre-selected combination at all for a multi-option product (see
        // defaultVariant()'s own javadoc for why - a mismatch between this and whatever a
        // browser restores client-side used to cause the product photo to visibly "jump" right
        // after load) - none of its radios are pre-checked in product-detail.html either.
        MedusaProduct.Option groesse = new MedusaProduct.Option("Größe", List.of(
                new MedusaProduct.Option.Value("M", 0), new MedusaProduct.Option.Value("L", 1)));
        MedusaProduct.Option ausfuehrung = new MedusaProduct.Option("Ausführung", List.of(
                new MedusaProduct.Option.Value("Ohne Flock", 0),
                new MedusaProduct.Option.Value("Spezial Flock", 1)));
        MedusaProduct.Variant mFlock = twoOptionVariant("v1", groesse, "M", ausfuehrung, "Spezial Flock");
        MedusaProduct.Variant mOhne = twoOptionVariant("v2", groesse, "M", ausfuehrung, "Ohne Flock");
        MedusaProduct.Variant lOhne = twoOptionVariant("v3", groesse, "L", ausfuehrung, "Ohne Flock");
        var product = new MedusaProduct("trikot", "Trikot", null, null, null, List.of(),
                List.of(mFlock, mOhne, lOhne), List.of(groesse, ausfuehrung), null);

        assertNull(product.defaultVariant());
    }

    @Test
    void defaultVariantIsTheSingleVariantForASingleOptionSingleVariantProduct() {
        var variant = size("Einheitsgröße", "10", 2, false);
        var product = shirt(variant);

        assertEquals(variant, product.defaultVariant());
    }

    @Test
    void defaultVariantIsNullForAFlatMultiVariantSingleOptionList() {
        // Matches product-detail.html: none of a flat Größe list's radios are pre-checked by
        // default when there's more than one variant - the customer must actively pick one.
        var product = shirt(size("S", "10", 2, false), size("M", "10", 2, false));

        assertNull(product.defaultVariant());
    }

    @Test
    void initialCoverImageUrlAlwaysUsesTheGeneralGalleryForAMultiOptionProductEvenIfAVariantHasItsOwnImage() {
        // No defaultVariant() to prefer an own image from anymore for a multi-option product
        // (see its own javadoc) - the general gallery's own first image is shown instead,
        // regardless of what any individual variant's own image would otherwise have been.
        var front = new MedusaProduct.Image("https://example.com/front.png");
        var ohneFlockBack = new MedusaProduct.Image("https://example.com/ohne-flock-back.png");
        MedusaProduct.Option groesse = new MedusaProduct.Option("Größe", List.of(new MedusaProduct.Option.Value("M", 0)));
        MedusaProduct.Option ausfuehrung = new MedusaProduct.Option("Ausführung",
                List.of(new MedusaProduct.Option.Value("Ohne Flock", 0)));
        MedusaProduct.Variant mOhne = twoOptionVariant("v1", groesse, "M", ausfuehrung, "Ohne Flock", ohneFlockBack);
        var product = new MedusaProduct("trikot", "Trikot", null, null, null,
                List.of(front, ohneFlockBack), List.of(mOhne), List.of(groesse, ausfuehrung), null);

        assertEquals("https://example.com/front.png", product.initialCoverImageUrl());
    }

    @Test
    void canShowMultipleImagesIsTrueWhenAVariantHasItsOwnImageEvenWithOnlyOneGenericImage() {
        // The real case this guards: a multi-option product (e.g. Trikot) with only one SHARED
        // generic image (the immune front view, see genericImages()) but each Ausführung its
        // own exclusive back print - before any variant is picked (no pre-selection, see
        // defaultVariant()) the thumbnail strip must still stay visible instead of only
        // appearing once a variant with its own image happens to be chosen.
        var front = new MedusaProduct.Image("https://example.com/front.png");
        var ohneFlockBack = new MedusaProduct.Image("https://example.com/ohne-flock-back.png");
        MedusaProduct.Option groesse = new MedusaProduct.Option("Größe", List.of(new MedusaProduct.Option.Value("M", 0)));
        MedusaProduct.Option ausfuehrung = new MedusaProduct.Option("Ausführung",
                List.of(new MedusaProduct.Option.Value("Ohne Flock", 0)));
        MedusaProduct.Variant mOhne = twoOptionVariant("v1", groesse, "M", ausfuehrung, "Ohne Flock", ohneFlockBack);
        var product = new MedusaProduct("trikot", "Trikot", null, null, null,
                List.of(front, ohneFlockBack), List.of(mOhne), List.of(groesse, ausfuehrung), null);

        assertTrue(product.canShowMultipleImages());
    }

    @Test
    void canShowMultipleImagesIsFalseWithOnlyOneImageAndNoVariantOwnImages() {
        var product = shirt(size("Einheitsgröße", "10", 2, false));

        assertFalse(product.canShowMultipleImages());
    }

    @Test
    void initialCoverImageUrlFallsBackToTheThumbnailWithoutAnyGalleryImages() {
        var product = new MedusaProduct("shirt", "Shirt", null, null,
                "https://example.com/thumb.png", List.of(), List.of(), List.of(), null);

        assertEquals("https://example.com/thumb.png", product.initialCoverImageUrl());
    }

    @Test
    void defaultRueckennummerAndRueckennameComeFromMetadata() {
        var product = new MedusaProduct("trikot", "Trikot", null, null, null, List.of(), List.of(), List.of(),
                Map.of("default_rueckennummer", "27", "default_rueckenname", "Heimfeld"));

        assertEquals("27", product.defaultRueckennummer());
        assertEquals("Heimfeld", product.defaultRueckenname());
    }

    @Test
    void defaultRueckennummerAcceptsABareJsonNumberTooNotOnlyAQuotedString() {
        var product = new MedusaProduct("trikot", "Trikot", null, null, null, List.of(), List.of(), List.of(),
                Map.of("default_rueckennummer", 27));

        assertEquals("27", product.defaultRueckennummer());
    }

    @Test
    void defaultRueckennummerAndRueckennameAreNullWithoutMetadata() {
        var product = new MedusaProduct("shirt", "Shirt", null, null, null, List.of(), List.of(), List.of(), null);

        assertNull(product.defaultRueckennummer());
        assertNull(product.defaultRueckenname());
    }
}
