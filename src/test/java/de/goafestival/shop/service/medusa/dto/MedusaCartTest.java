package de.goafestival.shop.service.medusa.dto;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins down the cart's "only a genuinely personalized item gets its own variant image, every
 * other line keeps the regular product photo" rule (MedusaCart.LineItem.previewImageUrl()) -
 * see its own javadoc for why that's not simply "use the variant's image whenever it has one".
 */
class MedusaCartTest {

    @Test
    void personalizedItemUsesItsOwnVariantImage() {
        var personalizedVariant = variant("v-personal", "https://example.com/back-template.png");
        var product = productWith(personalizedVariant);
        var item = lineItem("v-personal", "https://example.com/front.png",
                Map.of("rueckennummer", "27", "rueckenname", "Heimfeld"));

        assertEquals("https://example.com/back-template.png", item.previewImageUrl(product));
    }

    @Test
    void personalizedItemIgnoresTheGenericImageMedusaAlwaysInjectsIntoVariantImages() {
        // Confirmed Medusa 2.18.0 bug (see MedusaStoreClient.getProduct()): a variant's own
        // "images" always also contains the product's own rank-0 generic image, no matter which
        // variant you ask for - naively taking imageUrls().get(0) (the bug this test guards
        // against) then picks THAT generic image instead of the variant's genuinely own one,
        // whichever happens to come first in Medusa's response.
        var genericFront = new MedusaProduct.Image("https://example.com/front-generic.png");
        var personalizedVariant = new MedusaProduct.Variant("v-personal", "v-personal", null, null,
                null, null, List.of(), null,
                List.of(genericFront, new MedusaProduct.Image("https://example.com/back-template.png")));
        var product = new MedusaProduct("trikot", "Trikot", null, null, null,
                List.of(genericFront), List.of(personalizedVariant), List.of(), null);
        var item = lineItem("v-personal", "https://example.com/front.png",
                Map.of("rueckennummer", "27", "rueckenname", "Heimfeld"));

        assertEquals("https://example.com/back-template.png", item.previewImageUrl(product));
    }

    @Test
    void showsPersonalizedImageOnlyWhenTheVariantActuallyHasItsOwnImage() {
        var personalizedVariant = variant("v-personal", "https://example.com/back-template.png");
        var product = productWith(personalizedVariant);
        var personalizedItem = lineItem("v-personal", "https://example.com/front.png",
                Map.of("rueckennummer", "27", "rueckenname", "Heimfeld"));
        assertTrue(personalizedItem.showsPersonalizedImage(product));

        // Same metadata, but this variant has no own image configured in Medusa (yet) - the
        // cart.html overlay must not be drawn on top of the unrelated regular front view then.
        var bareVariant = variant("v-bare", null);
        var bareProduct = productWith(bareVariant);
        var bareItem = lineItem("v-bare", "https://example.com/front.png",
                Map.of("rueckennummer", "27", "rueckenname", "Heimfeld"));
        assertFalse(bareItem.showsPersonalizedImage(bareProduct));
    }

    @Test
    void personalizationDigitsAndNameReadFromMetadata() {
        var item = lineItem("v-1", null, Map.of("rueckennummer", "7", "rueckenname", "Heimfeld"));

        assertEquals(List.of("7"), item.personalizationDigits());
        assertEquals("Heimfeld", item.personalizationName());
    }

    @Test
    void personalizationDigitsIsEmptyWithoutRueckennummerMetadata() {
        var item = lineItem("v-1", null, Map.of());

        assertEquals(List.of(), item.personalizationDigits());
        assertNull(item.personalizationName());
    }

    @Test
    void nonPersonalizedItemKeepsTheRegularThumbnailEvenIfItsVariantHasItsOwnImage() {
        // "Spezial Flock" might also have its own image configured in Medusa, but without
        // rueckennummer/rueckenname metadata the cart must still show the regular front view.
        var flockVariant = variant("v-flock", "https://example.com/flock-back.png");
        var product = productWith(flockVariant);
        var item = lineItem("v-flock", "https://example.com/front.png", Map.of());

        assertEquals("https://example.com/front.png", item.previewImageUrl(product));
    }

    @Test
    void fallsBackToTheProductsCardImageWhenTheLineItemHasNoThumbnailAtAll() {
        var product = new MedusaProduct("shirt", "Shirt", null, null, "https://example.com/card.png",
                List.of(), List.of(), List.of(), null);
        var item = lineItem("v-1", null, Map.of());

        assertEquals("https://example.com/card.png", item.previewImageUrl(product));
    }

    @Test
    void returnsNullWithNeitherAThumbnailNorAResolvedProduct() {
        var item = lineItem("v-1", null, Map.of());

        assertNull(item.previewImageUrl(null));
    }

    private static MedusaCart.LineItem lineItem(String variantId, String thumbnail, Map<String, Object> metadata) {
        return new MedusaCart.LineItem("item_1", "Trikot", thumbnail, "trikot", variantId, "M",
                1, new BigDecimal("35.00"), null, metadata);
    }

    private static MedusaProduct.Variant variant(String id, String ownImageUrl) {
        return new MedusaProduct.Variant(id, id, null, null, null, null, List.of(), ownImageUrl, List.of());
    }

    private static MedusaProduct productWith(MedusaProduct.Variant variant) {
        return new MedusaProduct("trikot", "Trikot", null, null, null, List.of(), List.of(variant), List.of(), null);
    }
}
