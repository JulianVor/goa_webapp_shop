package de.goafestival.shop.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PriceObservationRepository extends JpaRepository<PriceObservation, Long> {

    Optional<PriceObservation> findTopByVariantIdOrderByObservedAtDesc(String variantId);

    /** The single observation representing the price that was active exactly at `cutoff`. */
    Optional<PriceObservation> findTopByVariantIdAndObservedAtBeforeOrderByObservedAtDesc(String variantId, Instant cutoff);

    List<PriceObservation> findByVariantIdAndObservedAtGreaterThanEqual(String variantId, Instant cutoff);

    /**
     * Every observation ever recorded for any of these variants, newest first - used to compute
     * lowestPriceLast30Days for a whole batch of variants (e.g. a product's variants on its
     * detail page) in one round-trip instead of two per variant - see
     * PriceHistoryService.lowestPricesLast30Days(List). A variant only ever accumulates a
     * handful of rows (one per actual price change, see recordIfChanged), so fetching
     * everything here and filtering/grouping in Java stays cheap even for a product with many
     * variants.
     */
    List<PriceObservation> findByVariantIdInOrderByObservedAtDesc(List<String> variantIds);
}
