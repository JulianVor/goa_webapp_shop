const countBadge = document.querySelector('[data-count-url]');
if (countBadge) {
    window.addEventListener('pageshow', async event => {
        if (!countBadge.hidden && !event.persisted) return;
        try {
            const response = await fetch(countBadge.dataset.countUrl);
            if (response.ok) {
                countBadge.textContent = await response.json();
                countBadge.hidden = false;
            }
        } catch {
            // The cart link still works if its optional item count is unavailable.
        }
    });
}

for (const quantityForm of document.querySelectorAll('.quantity-form')) {
    quantityForm.querySelector('button').hidden = true;
    quantityForm.addEventListener('change', () => quantityForm.requestSubmit());
}

const gallery = document.querySelector('.thumbs');
if (gallery) {
    gallery.addEventListener('click', event => {
        const thumb = event.target.closest('a');
        if (!thumb || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
        event.preventDefault();
        document.getElementById('product-photo').src = thumb.href;
        gallery.querySelector('[aria-current]')?.removeAttribute('aria-current');
        thumb.setAttribute('aria-current', 'true');
    });
}

// Hover-zoom on the main product photo (shop.css does the actual scaling on hover - desktop
// only, see its own comment there) - this just keeps transform-origin tracking the cursor, so
// the zoomed-in area is always wherever the mouse actually is, not a fixed center point.
// #product-photo itself is never recreated (only its src changes, see updateGallery() below),
// so one listener here, independent of the purchase form, covers every variant switch too -
// also runs for a product with no variants/purchase form at all (just a photo, no options).
const detailMedia = document.querySelector('.detail-media');
const productPhotoForZoom = document.getElementById('product-photo');
if (detailMedia && productPhotoForZoom) {
    detailMedia.addEventListener('mousemove', event => {
        const rect = detailMedia.getBoundingClientRect();
        const x = ((event.clientX - rect.left) / rect.width) * 100;
        const y = ((event.clientY - rect.top) / rect.height) * 100;
        productPhotoForZoom.style.transformOrigin = `${x}% ${y}%`;
    });
}

const form = document.querySelector('.purchase-form');
if (form) {
    // Every variant's id/stock/personalization-need/option-values/own-images - see
    // StorefrontController.variantDataJson(). Always present once there's at least one variant.
    const variantDataEl = document.getElementById('variant-data');
    const variantData = variantDataEl ? JSON.parse(variantDataEl.textContent) : [];
    const resolvedVariantIdInput = document.getElementById('resolved-variant-id');
    const combinationMessage = document.getElementById('combination-message');
    const submitButton = form.querySelector('button[type="submit"]');
    const productSoldOut = submitButton?.dataset.productSoldOut === 'true';
    const productPhoto = document.getElementById('product-photo');
    const thumbsStrip = document.querySelector('.thumbs');
    const previewNumber = document.getElementById('trikot-preview-number');
    const previewName = document.getElementById('trikot-preview-name');
    const numberInput = document.getElementById('personalization-number');
    const nameInput = document.getElementById('personalization-name');

    // The product's general gallery (always shown regardless of which variant is selected, e.g.
    // a Trikot's Vorderseite + Beispielrückseite), captured once here before updateGallery()
    // starts adding/removing the selected variant's own exclusive images on top - see
    // MedusaProduct.variantOnlyImageUrls(), which already excludes anything also in here.
    const genericThumbUrls = thumbsStrip
        ? Array.from(thumbsStrip.querySelectorAll('a')).map(a => a.href)
        : [];
    // NOT simply productPhoto's own src at this point - MedusaProduct.initialCoverImageUrl()
    // may have server-rendered that to the page's pre-selected variant's own image already (so
    // there's no client-side "jump" from the general photo to it right after load - see its
    // javadoc), so it isn't a reliable "generic" fallback reference for updateGallery() below.
    // genericThumbUrls' own first entry always is one, since it's unaffected by that.
    const defaultPhotoSrc = genericThumbUrls[0] ?? (productPhoto ? productPhoto.src : null);

    // Two-option products (e.g. a Trikot: Größe + Ausführung) render one choice-group per
    // option (see product-detail.html) instead of a flat, ambiguous list of all variants -
    // resolves which variant the current combination is, without a server round-trip.
    function resolveMultiOptionVariant() {
        if (!resolvedVariantIdInput) return;
        const selections = {};
        for (const input of form.querySelectorAll('.product-option-input:checked')) {
            selections[input.dataset.optionTitle] = input.value;
        }
        const keys = Object.keys(selections);
        const matched = variantData.find(v => keys.length === Object.keys(v.options).length
                && keys.every(key => v.options[key] === selections[key]));
        resolvedVariantIdInput.value = matched ? matched.id : '';
        if (combinationMessage) {
            if (!matched) {
                combinationMessage.textContent = 'Diese Kombination ist aktuell nicht verfügbar.';
                combinationMessage.hidden = false;
            } else if (matched.soldOut) {
                combinationMessage.textContent = 'Diese Kombination ist ausverkauft.';
                combinationMessage.hidden = false;
            } else {
                combinationMessage.hidden = true;
            }
        }
        if (submitButton) {
            submitButton.disabled = productSoldOut || !matched || matched.soldOut;
        }
    }

    /** The variant currently selected, whichever of the three product-detail.html modes is in
     * play: a single always-chosen variant (static hidden input), a flat per-variant radio list
     * (single option), or the resolved id from the multi-option picker above. */
    function currentVariantId() {
        if (resolvedVariantIdInput) {
            return resolvedVariantIdInput.value || null;
        }
        const checkedRadio = form.querySelector('input[type="radio"][name="variantId"]:checked');
        if (checkedRadio) return checkedRadio.value;
        const staticHidden = form.querySelector('input[type="hidden"][name="variantId"]');
        return staticHidden ? staticHidden.value : null;
    }

    // Live Rückennummer/Name overlay, built from per-digit images (not plain text - each digit
    // PNG has its own textured fill) plus the name as real text in the Anton webfont. Just an
    // approximation for the customer to check their spelling, not print-ready artwork.
    function updateTrikotPreview() {
        if (!previewNumber || !previewName) return;
        previewNumber.replaceChildren();
        const digits = (numberInput?.value ?? '').replace(/[^0-9]/g, '').slice(0, 2);
        for (const digit of digits) {
            const img = document.createElement('img');
            img.src = '/img/trikot/zahlen/' + digit + '.png';
            img.alt = '';
            // The digit's rendered width (needed for fitTrikotPreviewName()'s max-width) isn't
            // known until it has actually loaded and the browser can apply its "height: 100%;
            // width: auto" sizing - re-fit once that happens, not just right after insertion.
            img.addEventListener('load', fitTrikotPreviewName);
            previewNumber.appendChild(img);
        }
        previewName.textContent = nameInput?.value ?? '';
        fitTrikotPreviewName();
    }

    /**
     * The name's font-size shrinks - but never grows past its CSS default (7.2cqw, see
     * shop.css) - just enough that its full width never exceeds the width of TWO Rückennummer
     * digits, a fixed layout constraint (matches the real printed Trikot artwork) - NOT "however
     * many digits happen to be typed so far". A one-digit Rückennummer (e.g. "3") must still cap
     * the name at two digits' width, not shrink it down further just because only one digit is
     * currently shown - so this always scales up from a single digit's measured width (digits
     * aren't perfectly uniform width, but close enough for this preview) rather than using
     * previewNumber's own current width directly. Measured in the DOM rather than computed,
     * since it depends on the browser's actual font metrics for the current name text.
     */
    function fitTrikotPreviewName() {
        if (!previewNumber || !previewName) return;
        previewName.style.fontSize = '';
        const digitCount = previewNumber.children.length;
        if (digitCount === 0) return;
        const maxWidth = (previewNumber.getBoundingClientRect().width / digitCount) * 2;
        const naturalWidth = previewName.scrollWidth;
        if (maxWidth > 0 && naturalWidth > maxWidth) {
            const defaultSize = parseFloat(getComputedStyle(previewName).fontSize);
            previewName.style.fontSize = (defaultSize * maxWidth / naturalWidth) + 'px';
        }
    }
    window.addEventListener('resize', fitTrikotPreviewName);

    // A variant can have its own image(s) in Medusa (e.g. each Trikot Größe × Ausführung
    // combination its own back print). matched.images here already excludes anything also in
    // the product's general gallery (see MedusaProduct.variantOnlyImageUrls()) - only genuinely
    // exclusive images, shown ONLY while that exact variant is selected, added on top of the
    // general gallery (which always shows no matter the selection - genericThumbUrls above).
    // Most products have no per-variant images at all, so this just rebuilds the same general
    // thumbs every time - zero visible change for them.
    function updateGallery(matched) {
        if (!productPhoto) return;
        const variantUrls = matched?.images ?? [];
        const urls = [...genericThumbUrls, ...variantUrls];
        // Whichever image actually ends up as the main photo below - NOT always urls[0]: once a
        // variant has its own image, that one (not the generic front) is what's shown, so that's
        // the thumb that must get the "active" highlight too, wherever it ends up in the list.
        const activeUrl = variantUrls[0] ?? defaultPhotoSrc ?? '';
        if (thumbsStrip) {
            thumbsStrip.replaceChildren();
            urls.forEach((url, index) => {
                const link = document.createElement('a');
                link.href = url;
                if (url === activeUrl) link.setAttribute('aria-current', 'true');
                link.setAttribute('aria-label', `Ansicht ${index + 1} von ${urls.length} anzeigen`);
                const img = document.createElement('img');
                img.src = url;
                img.alt = '';
                img.loading = 'lazy';
                link.appendChild(img);
                thumbsStrip.appendChild(link);
            });
            thumbsStrip.hidden = urls.length <= 1;
        }
        productPhoto.src = activeUrl;
    }

    function updateSelection() {
        resolveMultiOptionVariant();
        const selectedId = currentVariantId();
        document.getElementById('initial-price').hidden = Boolean(selectedId);
        for (const price of document.querySelectorAll('[data-price-for]')) {
            price.hidden = price.dataset.priceFor !== selectedId;
        }
        const initialSku = document.getElementById('initial-sku');
        if (initialSku) {
            initialSku.hidden = Boolean(selectedId);
            for (const sku of document.querySelectorAll('[data-sku-for]')) {
                sku.hidden = sku.dataset.skuFor !== selectedId;
            }
        }
        const matched = variantData.find(v => v.id === selectedId) ?? null;

        // e.g. a Trikot's "Personalisierte Nummer / Name" variant - see
        // MedusaProduct.Variant.needsPersonalization(). "required" is set here, not as a
        // static attribute in the markup: a hidden fieldset's descendants are NOT excluded
        // from constraint validation (verified - an empty required field still blocks
        // form.requestSubmit() even while its ancestor has the "hidden" attribute), so a
        // permanently-"required" field would have blocked "In den Warenkorb" for every
        // product, always. Toggling it here in lockstep with "hidden" keeps it enforced only
        // while the fields are actually shown/relevant - the server re-checks this regardless
        // (see StorefrontController.addToCart) rather than trusting this toggle alone.
        const needsPersonalization = Boolean(matched?.needsPersonalization);
        const personalization = document.getElementById('personalization-fields');
        if (personalization) personalization.hidden = !needsPersonalization;
        if (numberInput) numberInput.required = needsPersonalization;
        if (nameInput) nameInput.required = needsPersonalization;

        // The live overlay only makes sense on top of THIS variant's own image (e.g. the
        // Trikot's blank back template) - not the general gallery's front view, which is what's
        // actually shown whenever a personalizable variant doesn't (yet) have its own image set
        // up in Medusa. The personalization fields themselves stay available regardless (the
        // order still needs the Rückennummer/Name either way), just not this visual preview.
        const showsOwnImage = Boolean(matched?.images?.length);
        const showPreviewOverlay = needsPersonalization && showsOwnImage;
        if (previewNumber) previewNumber.hidden = !showPreviewOverlay;
        if (previewName) previewName.hidden = !showPreviewOverlay;
        if (needsPersonalization) updateTrikotPreview();

        updateGallery(matched);
    }
    form.addEventListener('change', event => {
        updateSelection();
        // Jump the photo back into view on an actual variant switch (Größe/Ausführung radios) -
        // not on every form change, which would also fire while typing into the
        // Rückennummer/Name fields (annoying: those sit right below the photo already) or
        // changing quantity.
        if (event.target.type === 'radio') {
            document.querySelector('.detail-media')?.scrollIntoView({behavior: 'smooth', block: 'nearest'});
        }
    });
    window.addEventListener('pageshow', updateSelection);
    updateSelection();

    numberInput?.addEventListener('input', updateTrikotPreview);
    nameInput?.addEventListener('input', updateTrikotPreview);
}
