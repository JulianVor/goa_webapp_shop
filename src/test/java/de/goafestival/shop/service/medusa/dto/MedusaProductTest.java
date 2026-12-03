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

    @Test
    void genericImagesExcludesUrlsClaimedByAnyVariantsOwnImages() {
        var front = new MedusaProduct.Image("https://example.com/front.png");
        var backSample = new MedusaProduct.Image("https://example.com/back-sample.png");
        var variantBackUrl = new MedusaProduct.Image("https://example.com/variant-back.png");
        var variantBack = new MedusaProduct.Variant("v1", "M", null, null, null, null, List.of(), null,
                List.of(variantBackUrl));
        var product = new MedusaProduct("trikot", "Trikot", null, null, null,
                List.of(front, backSample, variantBackUrl), List.of(variantBack), List.of(), null);

        assertEquals(List.of(front, backSample), product.genericImages());
    }

    @Test
    void genericImagesKeepsFullListWhenNoVariantHasItsOwnImage() {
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
    void valuesForOptionCollectsDistinctValuesInFirstSeenOrder() {
        MedusaProduct.Option groesse = new MedusaProduct.Option("Größe");
        MedusaProduct.Option ausfuehrung = new MedusaProduct.Option("Ausführung");
        MedusaProduct.Variant v1 = twoOptionVariant("v1", groesse, "M", ausfuehrung, "Spezial Flock");
        MedusaProduct.Variant v2 = twoOptionVariant("v2", groesse, "L", ausfuehrung, "Spezial Flock");
        MedusaProduct.Variant v3 = twoOptionVariant("v3", groesse, "M", ausfuehrung, "Personalisierte Nummer / Name");
        var product = new MedusaProduct("trikot", "Trikot", null, null, null, List.of(), List.of(v1, v2, v3),
                List.of(groesse, ausfuehrung), null);

        assertEquals(List.of("M", "L"), product.valuesForOption("Größe"));
        assertEquals(List.of("Spezial Flock", "Personalisierte Nummer / Name"), product.valuesForOption("Ausführung"));
    }

    @Test
    void optionValuesByTitleKeysEachValueByItsOwnOption() {
        MedusaProduct.Option groesse = new MedusaProduct.Option("Größe");
        MedusaProduct.Option ausfuehrung = new MedusaProduct.Option("Ausführung");
        MedusaProduct.Variant variant = twoOptionVariant("v1", groesse, "M", ausfuehrung, "Spezial Flock");

        assertEquals(Map.of("Größe", "M", "Ausführung", "Spezial Flock"), variant.optionValuesByTitle());
    }

    private MedusaProduct.Variant twoOptionVariant(String id, MedusaProduct.Option option1, String value1,
                                                     MedusaProduct.Option option2, String value2) {
        return new MedusaProduct.Variant(id, value1 + " / " + value2, null, null, null, null,
                List.of(new MedusaProduct.Variant.OptionValue(value1, option1),
                        new MedusaProduct.Variant.OptionValue(value2, option2)), null, List.of());
    }
}
