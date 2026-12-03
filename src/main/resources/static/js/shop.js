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

const form = document.querySelector('.purchase-form');
if (form) {
    // Every variant's id/stock/personalization-need/option-values/own-image - see
    // StorefrontController.variantDataJson(). Always present once there's at least one variant.
    const variantDataEl = document.getElementById('variant-data');
    const variantData = variantDataEl ? JSON.parse(variantDataEl.textContent) : [];
    const resolvedVariantIdInput = document.getElementById('resolved-variant-id');
    const combinationMessage = document.getElementById('combination-message');
    const submitButton = form.querySelector('button[type="submit"]');
    const productSoldOut = submitButton?.dataset.productSoldOut === 'true';
    const productPhoto = document.getElementById('product-photo');
    const thumbsStrip = document.querySelector('.thumbs');
    const defaultPhotoSrc = productPhoto ? productPhoto.src : null;
    const previewNumber = document.getElementById('trikot-preview-number');
    const previewName = document.getElementById('trikot-preview-name');
    const numberInput = document.getElementById('personalization-number');
    const nameInput = document.getElementById('personalization-name');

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
     * shop.css) - just enough that its full width never exceeds the Rückennummer digits'
     * rendered width next to it, the maximum text width asked for. Measured in the DOM rather
     * than computed, since it depends on both the browser's actual font metrics for the
     * current text and how many Rückennummer digits are currently shown (1 vs. 2).
     */
    function fitTrikotPreviewName() {
        if (!previewNumber || !previewName) return;
        previewName.style.fontSize = '';
        const maxWidth = previewNumber.getBoundingClientRect().width;
        const naturalWidth = previewName.scrollWidth;
        if (maxWidth > 0 && naturalWidth > maxWidth) {
            const defaultSize = parseFloat(getComputedStyle(previewName).fontSize);
            previewName.style.fontSize = (defaultSize * maxWidth / naturalWidth) + 'px';
        }
    }
    window.addEventListener('resize', fitTrikotPreviewName);

    // A variant can have its own image in Medusa (e.g. each Trikot combination its own back
    // print, see MedusaProduct.Variant.imageForDisplay()) - shown in place of this product's
    // general gallery image while that variant is selected, with the thumb strip (which would
    // otherwise suggest other, unrelated angles) hidden meanwhile. Falls back to the original
    // gallery image/thumbs for any variant without its own image - most products.
    function updateVariantImage(matched) {
        if (!productPhoto) return;
        if (matched?.image) {
            productPhoto.src = matched.image;
            if (thumbsStrip) thumbsStrip.hidden = true;
        } else {
            if (defaultPhotoSrc) productPhoto.src = defaultPhotoSrc;
            if (thumbsStrip) thumbsStrip.hidden = false;
        }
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
        if (previewNumber) previewNumber.hidden = !needsPersonalization;
        if (previewName) previewName.hidden = !needsPersonalization;
        if (needsPersonalization) updateTrikotPreview();

        updateVariantImage(matched);
    }
    form.addEventListener('change', updateSelection);
    window.addEventListener('pageshow', updateSelection);
    updateSelection();

    numberInput?.addEventListener('input', updateTrikotPreview);
    nameInput?.addEventListener('input', updateTrikotPreview);
}
