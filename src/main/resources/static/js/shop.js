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
    // Two-option products (e.g. a Trikot: Größe + Ausführung) render one choice-group per
    // option (see product-detail.html) instead of a flat, ambiguous list of all variants -
    // #variant-data carries every variant's id/stock/personalization/option-values so the
    // matching variant can be resolved here without a server round-trip per combination.
    const variantDataEl = document.getElementById('variant-data');
    const variantData = variantDataEl ? JSON.parse(variantDataEl.textContent) : null;
    const resolvedVariantIdInput = document.getElementById('resolved-variant-id');
    const combinationMessage = document.getElementById('combination-message');
    const submitButton = form.querySelector('button[type="submit"]');
    const productSoldOut = submitButton?.dataset.productSoldOut === 'true';

    function resolveMultiOptionVariant() {
        if (!variantData || !resolvedVariantIdInput) return;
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

    function showVariantPrice() {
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
        // e.g. a Trikot's "Personalisierte Nummer / Name" variant - see
        // MedusaProduct.Variant.needsPersonalization(). The fields themselves have no
        // "required" attribute of their own: a hidden fieldset's descendants are already
        // excluded from form validation, and the server re-checks this regardless (see
        // StorefrontController.addToCart) rather than trusting this toggle alone.
        const personalization = document.getElementById('personalization-fields');
        if (personalization) {
            let needsPersonalization;
            if (variantData) {
                needsPersonalization = Boolean(variantData.find(v => v.id === selectedId)?.needsPersonalization);
            } else {
                const checkedRadio = form.querySelector('input[name="variantId"]:checked');
                needsPersonalization = checkedRadio?.dataset.needsPersonalization === 'true';
            }
            personalization.hidden = !needsPersonalization;
        }
    }

    function updateSelection() {
        resolveMultiOptionVariant();
        showVariantPrice();
    }
    form.addEventListener('change', updateSelection);
    window.addEventListener('pageshow', updateSelection);
    updateSelection();

    // Live Trikot-back preview, built from per-digit images (not plain text - each digit
    // PNG has its own textured fill) plus the name as real text in the Anton webfont. Just
    // an approximation for the customer to check their spelling, not print-ready artwork.
    const previewNumber = document.getElementById('trikot-preview-number');
    const previewName = document.getElementById('trikot-preview-name');
    const numberInput = document.getElementById('personalization-number');
    const nameInput = document.getElementById('personalization-name');
    if (previewNumber && previewName && numberInput && nameInput) {
        function updateTrikotPreview() {
            previewNumber.replaceChildren();
            const digits = numberInput.value.replace(/[^0-9]/g, '').slice(0, 2);
            for (const digit of digits) {
                const img = document.createElement('img');
                img.src = '/img/trikot/zahlen/' + digit + '.png';
                img.alt = '';
                previewNumber.appendChild(img);
            }
            previewName.textContent = nameInput.value;
        }
        numberInput.addEventListener('input', updateTrikotPreview);
        nameInput.addEventListener('input', updateTrikotPreview);
        window.addEventListener('pageshow', updateTrikotPreview);
        updateTrikotPreview();
    }
}
