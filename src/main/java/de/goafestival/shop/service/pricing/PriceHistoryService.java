package de.goafestival.shop.service.pricing;

import de.goafestival.shop.domain.PriceObservation;
import de.goafestival.shop.domain.PriceObservationRepository;
import de.goafestival.shop.service.medusa.MedusaStoreClient;
import de.goafestival.shop.service.medusa.dto.MedusaProduct;
import jakarta.annotation.PostConstruct;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Builds and reads this shop's own history of prices actually shown for each variant - the
 * only legally usable basis for a "X% off, was Y€" claim (§11 PAngV requires the lowest price
 * actually applied in the last 30 days; Medusa's own Price List "original_amount" is just
 * whatever an admin typed in, not a verified record of prices actually charged - see
 * PriceObservation's javadoc). A genuine future markdown (raise the price for a while, then
 * lower it again) is picked up and shown as a compliant sale automatically, with no admin
 * action beyond changing the Medusa price itself.
 */
@Service
public class PriceHistoryService {

    private static final Logger log = LoggerFactory.getLogger(PriceHistoryService.class);

    private final MedusaStoreClient medusaStoreClient;
    private final PriceObservationRepository repository;

    public PriceHistoryService(MedusaStoreClient medusaStoreClient, PriceObservationRepository repository) {
        this.medusaStoreClient = medusaStoreClient;
        this.repository = repository;
    }

    /**
     * Records today's starting baseline immediately on startup, rather than waiting for the
     * first scheduled run - otherwise a freshly deployed instance would have zero price history
     * for up to a day, and every price would look like a (wrongly) un-trackable brand new one.
     */
    @PostConstruct
    void recordOnStartup() {
        recordObservations();
    }

    @Scheduled(cron = "0 17 3 * * *")
    public void recordObservations() {
        List<MedusaProduct> products;
        try {
            products = medusaStoreClient.listAllProductsForPriceTracking();
        } catch (Exception e) {
            log.warn("Preis-Tracking: Produkte konnten nicht von Medusa geladen werden ({})", e.getMessage());
            return;
        }
        for (MedusaProduct product : products) {
            if (product.variants() == null) {
                continue;
            }
            for (MedusaProduct.Variant variant : product.variants()) {
                MedusaProduct.CalculatedPrice price = variant.calculated_price();
                if (price == null || price.calculated_amount() == null) {
                    continue;
                }
                recordIfChanged(variant.id(), price.calculated_amount(), price.currency_code());
            }
        }
    }

    @Transactional
    void recordIfChanged(String variantId, BigDecimal amount, String currencyCode) {
        Optional<PriceObservation> latest = repository.findTopByVariantIdOrderByObservedAtDesc(variantId);
        if (latest.isPresent() && latest.get().getAmount().compareTo(amount) == 0) {
            return;
        }
        PriceObservation observation = new PriceObservation();
        observation.setVariantId(variantId);
        observation.setAmount(amount);
        observation.setCurrencyCode(currencyCode);
        observation.setObservedAt(Instant.now());
        repository.save(observation);
    }

    /**
     * The lowest price actually recorded for this variant in the last 30 days - or, if it has
     * been tracked for less than 30 days so far, since tracking began (same "since the offer
     * began" exception §11 PAngV itself allows for goods on the market under 30 days). Null if
     * nothing has ever been recorded yet for this variant (e.g. the very first run hasn't
     * reached it, or it has no price at all).
     */
    public BigDecimal lowestPriceLast30Days(String variantId) {
        Instant cutoff = Instant.now().minus(30, ChronoUnit.DAYS);
        List<BigDecimal> amounts = new ArrayList<>();
        repository.findTopByVariantIdAndObservedAtBeforeOrderByObservedAtDesc(variantId, cutoff)
                .ifPresent(o -> amounts.add(o.getAmount()));
        repository.findByVariantIdAndObservedAtGreaterThanEqual(variantId, cutoff)
                .forEach(o -> amounts.add(o.getAmount()));
        return amounts.stream().min(BigDecimal::compareTo).orElse(null);
    }

    /** What to actually show for this variant - see PriceDisplay's javadoc. */
    public PriceDisplay resolve(MedusaProduct.Variant variant) {
        MedusaProduct.CalculatedPrice price = variant.calculated_price();
        BigDecimal legalLowest = lowestPriceLast30Days(variant.id());
        return PriceDisplay.of(price.calculated_amount(), price.currency_code(), legalLowest);
    }

    /**
     * lowestPriceLast30Days(String), for every one of these variant ids at once, in a single
     * database round-trip instead of two per variant - see resolveAll()/
     * findByVariantIdInOrderByObservedAtDesc()'s own javadoc for why this matters (a product
     * with many variants, e.g. a Trikot's Größe x Ausführung combinations, otherwise did 2×N
     * sequential queries just to render its own detail page).
     */
    public Map<String, BigDecimal> lowestPricesLast30Days(List<String> variantIds) {
        if (variantIds.isEmpty()) {
            return Map.of();
        }
        Instant cutoff = Instant.now().minus(30, ChronoUnit.DAYS);
        Map<String, List<PriceObservation>> byVariant = repository.findByVariantIdInOrderByObservedAtDesc(variantIds)
                .stream().collect(Collectors.groupingBy(PriceObservation::getVariantId));
        Map<String, BigDecimal> lowestByVariant = new LinkedHashMap<>();
        for (String variantId : variantIds) {
            List<PriceObservation> observations = byVariant.getOrDefault(variantId, List.of());
            List<BigDecimal> amounts = new ArrayList<>();
            // Already sorted newest-first (see the repository method), so the first one that's
            // before the cutoff is exactly the single "price active at cutoff" observation that
            // findTopByVariantIdAndObservedAtBeforeOrderByObservedAtDesc(variantId, cutoff) would
            // have returned on its own.
            observations.stream().filter(o -> o.getObservedAt().isBefore(cutoff)).findFirst()
                    .ifPresent(o -> amounts.add(o.getAmount()));
            observations.stream().filter(o -> !o.getObservedAt().isBefore(cutoff))
                    .forEach(o -> amounts.add(o.getAmount()));
            lowestByVariant.put(variantId, amounts.stream().min(BigDecimal::compareTo).orElse(null));
        }
        return lowestByVariant;
    }

    /**
     * resolve(Variant) for every one of these variants at once - see lowestPricesLast30Days(List)
     * for why this is worth using over calling resolve() in a loop whenever there's more than a
     * couple of variants (see StorefrontController.productDetail()).
     */
    public Map<String, PriceDisplay> resolveAll(List<MedusaProduct.Variant> variants) {
        List<String> variantIds = variants.stream()
                .filter(variant -> variant.calculated_price() != null && variant.calculated_price().calculated_amount() != null)
                .map(MedusaProduct.Variant::id)
                .toList();
        Map<String, BigDecimal> lowestByVariant = lowestPricesLast30Days(variantIds);
        Map<String, PriceDisplay> displays = new LinkedHashMap<>();
        for (MedusaProduct.Variant variant : variants) {
            MedusaProduct.CalculatedPrice price = variant.calculated_price();
            if (price == null || price.calculated_amount() == null) {
                continue;
            }
            displays.put(variant.id(), PriceDisplay.of(price.calculated_amount(), price.currency_code(),
                    lowestByVariant.get(variant.id())));
        }
        return displays;
    }
}
