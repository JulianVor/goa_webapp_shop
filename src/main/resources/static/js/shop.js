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
    function showVariantPrice() {
        const selected = form.querySelector('input[name="variantId"]:checked');
        document.getElementById('initial-price').hidden = Boolean(selected);
        for (const price of document.querySelectorAll('[data-price-for]')) {
            price.hidden = price.dataset.priceFor !== selected?.value;
        }
        const initialSku = document.getElementById('initial-sku');
        if (initialSku) {
            initialSku.hidden = Boolean(selected);
            for (const sku of document.querySelectorAll('[data-sku-for]')) {
                sku.hidden = sku.dataset.skuFor !== selected?.value;
            }
        }
        // e.g. a Trikot's "Personalisierte Nummer / Name" variant - see
        // MedusaProduct.Variant.needsPersonalization(). The fields themselves have no
        // "required" attribute of their own: a hidden fieldset's descendants are already
        // excluded from form validation, and the server re-checks this regardless (see
        // StorefrontController.addToCart) rather than trusting this toggle alone.
        const personalization = document.getElementById('personalization-fields');
        if (personalization) {
            personalization.hidden = selected?.dataset.needsPersonalization !== 'true';
        }
    }
    form.addEventListener('change', showVariantPrice);
    window.addEventListener('pageshow', showVariantPrice);
    showVariantPrice();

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
