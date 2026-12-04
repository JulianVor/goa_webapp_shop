# goa_webapp_shop

Der öffentliche Festivalshop-Storefront für `shop.heimfeld.life` - Spring Boot + Thymeleaf,
genau wie [goa_webapp](https://github.com/JulianVor/goa_webapp), aber ohne eigene
Produktdaten: die kommen vollständig über die Store-API von
[goa_webapp_shop_admin](https://github.com/JulianVor/goa_webapp_shop_admin) (ein
Medusa.js-Backend inkl. Admin-Dashboard).

## Architektur

```
                      Caddy (Reverse Proxy)
                    /                      \
        shop.heimfeld.life          shop-admin.heimfeld.life
               |                              |
      goa_webapp_shop (dieses Repo)      goa_webapp_shop_admin (Medusa)
       eigene kleine Postgres-DB          eigene Postgres-DB + Redis
       (nur ShopSettings)                 (Produkte, Varianten, Preise,
               |                           Lagerbestand, Bestellungen)
               └──── Store-API-Calls ────────────┘
```

Dieses Repo hält **keine** Produkt-, Preis- oder Bestelldaten - die liegen komplett in
Medusa und werden über das **Medusa Admin Dashboard** gepflegt (erreichbar unter
`MEDUSA_ADMIN_URL`, z.B. `shop-admin.heimfeld.life/app`). Der eigene `/admin`-Bereich
hier deckt nur ab, was Medusa nicht mitbringt:

- Impressum, AGB, Widerrufsbelehrung, Datenschutzerklärung
- Wartungsmodus-Schalter ("Festivalshop kommt bald" statt Sortiment)
- Kontakt-E-Mail
- Testzugang: sperrt den kompletten Shop (nicht nur `/admin`) hinter einer
  HTTP-Basic-Anmeldeabfrage des Browsers, mit denselben Zugangsdaten wie der Admin-Login
  (`ADMIN_USERNAME`/`ADMIN_PASSWORD`) - genau wie goa_webapp's eigener Testzugang (siehe
  dessen `SiteLockFilter`). Hier: `ShopLockFilter`, läuft vor Spring Security und greift
  deshalb auch für `/admin` und `/login` selbst. Standardmäßig aus.

## Vorbestellungen (Preorder)

Für Artikel mit festem Annahmeschluss (z.B. das Festival-Shirt für die nächste Ausgabe) -
ganz ohne Custom-Code in Medusa, ganz ohne eigenes Datenmodell: im Medusa Admin Dashboard
am jeweiligen Produkt unter **Metadata** folgende Keys setzen:

```json
{
  "preorder": true,
  "preorder_deadline": "2027-06-01T00:00:00+02:00",
  "pickup_only": true
}
```

- `preorder_deadline` ist ISO-8601 mit Zeitzonen-Offset (siehe Beispiel) - ohne Offset
  schlägt das Parsen fehl und das Produkt bleibt (absichtlich fail-open) sichtbar.
- `pickup_only` ist optional und zeigt den Hinweis "Nur Abholung auf dem Festival" an.
  Damit das auch im Checkout wirkt (kein Versandzwang/keine Versandkosten für dieses
  Produkt), muss es zusätzlich im Medusa Admin einem eigenen **Shipping Profile**
  zugewiesen werden (Produkt bearbeiten → Organize → Shipping Profile), das eine eigene,
  kostenlose Versandart hat (Settings → Locations → bei der Service Zone eine neue
  Shipping Option anlegen, z.B. "Abholung beim Festival", Preis 0 €). Der Checkout
  erkennt automatisch, wenn ein Warenkorb Artikel aus mehreren Shipping Profiles enthält
  (z.B. ein Abhol-Artikel zusammen mit einem Versand-Artikel) und lässt pro Profile eine
  eigene Versandart wählen (siehe `ShippingGrouping`). Ohne eigenes Shipping Profile
  bleibt ein `pickup_only`-Produkt im Standard-Profile und wird ganz normal mit
  Versandkosten berechnet - das Metadata-Feld allein reicht dafür nicht.
- Nach Ablauf von `preorder_deadline` verschwindet das Produkt automatisch aus der
  Übersicht und die Detailseite liefert 404 - keine manuelle Aktion nötig.
- Ein Produkt ohne `preorder: true` ist komplett unbeeinflusst - normaler Lagerartikel.

Die Prüfung läuft ausschließlich in diesem Storefront (`MedusaProduct.isPreorderExpired()`
in `StorefrontController`), nicht in Medusa selbst - bewusst, um
`goa_webapp_shop_admin` als unverändertes `@medusajs/medusa`-Projekt zu erhalten (siehe
dessen README). Ein direkter API-Call gegen Medusas Store-API am Storefront vorbei würde
die Deadline nicht kennen - für die Shop-Größe ein akzeptiertes Restrisiko, keine
Serverseitige Hard-Sperre in Medusa.

## Personalisierte Artikel (z.B. Trikot mit Rückennummer/Name)

Für einen Artikel mit einer "Ausführung"-Auswahl wie bei einem Trikot - Standard/Spezial
Flock vs. individuell mit Rückennummer und Name - gilt eine bewusste Aufteilung:

- **Die Auswahl selbst** (Dropdown "Personalisierte Nummer / Name" vs. "Spezial Flock")
  ist eine ganz normale Medusa-**Product Option**, genau wie "Größe" - keine Sonderlogik,
  kein Custom-Code in Medusa nötig:
  1. Im Medusa Admin am Produkt (z.B. "Trikot") eine zweite Option anlegen, z.B. mit dem
     Titel "Ausführung", und als Werte **exakt** `Personalisierte Nummer / Name` und
     `Spezial Flock` eintragen (Groß-/Kleinschreibung ist beim ersten Wert egal, der Text
     selbst muss aber stimmen - siehe `MedusaProduct.PERSONALIZATION_OPTION_VALUE`).
  2. Medusa erzeugt daraus automatisch die Varianten-Matrix (Größe × Ausführung) - jede
     Variante bekommt ihren eigenen Preis, z.B. Personalisierung/Spezial-Flock 5 € teurer
     als die Standard-Variante, falls gewünscht. Ganz normale Medusa-Variantenpflege,
     nichts Besonderes zu beachten.
  3. Auf der Produktseite werden **zwei Optionen automatisch als zwei getrennte
     Auswahlgruppen** angezeigt (Größe-Gruppe + Ausführung-Gruppe), statt einer einzigen
     langen, mehrdeutigen Liste aller Varianten (bei der z.B. zweimal "M" ohne erkennbaren
     Unterschied aufgetaucht wäre) - siehe `MedusaProduct.valuesForOption()` und den
     `multiOption`-Zweig in `product-detail.html`/`shop.js`. Ein Produkt mit nur einer
     Option (z.B. das normale Festivalshirt mit nur "Größe") zeigt weiterhin die bisherige
     flache Liste, unverändert. Welche Kombination der Kunde gerade gewählt hat, wird rein
     im Browser aufgelöst (`#variant-data`, von `StorefrontController.productDetail()` als
     JSON mitgeschickt) - fehlt eine Kombination oder ist sie ausverkauft, erscheint ein
     Hinweis statt eines mehrdeutigen Buttons. Die Reihenfolge der Buttons pro Gruppe (und
     damit auch, welcher Wert beim Laden vorausgewählt ist - der jeweils erste) folgt der
     Reihenfolge, die im Medusa Admin unter Products → Options per Drag-and-drop für diese
     Option festgelegt ist (das "Rank"-Feld jedes Options-Werts), nicht der Reihenfolge, in
     der die Varianten von Medusa zurückgegeben werden. Bei "Ausführung" lohnt es sich
     daher, "Spezial Flock" vor "Personalisierte Nummer / Name" einzusortieren, damit die
     Personalisierungsfelder nicht unnötig schon beim ersten Seitenaufruf aufklappen.
- **Die Rückennummer und der Name selbst** sind dagegen **keine** Medusa-Variante (dafür
  gäbe es unendlich viele Kombinationen) und werden **nirgends in Medusa eingepflegt**.
  Stattdessen fragt die Produktseite diese beiden Felder direkt beim Kunden ab, sobald er
  eine Variante mit dem Options-Wert `Personalisierte Nummer / Name` auswählt (siehe
  `MedusaProduct.Variant.needsPersonalization()`), und schickt sie beim "In den
  Warenkorb" als Line-Item-**Metadata** mit (`rueckennummer`/`rueckenname`) - beide Felder
  sind Pflicht, serverseitig geprüft (`StorefrontController.addToCart`: leer → Browser
  bleibt auf der Produktseite mit sichtbarer Fehlermeldung, kein stilles Nichtstun) *und*
  im Browser (`required` wird in `shop.js` dynamisch gesetzt, nicht statisch im Markup -
  ein dauerhaft "required" Feld in einem versteckten Fieldset hätte sonst "In den
  Warenkorb" für **jedes** Produkt blockiert, da ein verstecktes Pflichtfeld die
  Formular-Validierung trotzdem nicht umgeht, wie sich testen lässt).
  Die beiden Felder können optional mit einem **Vorschlag** vorausgefüllt werden, den der
  Kunde frei überschreiben kann - z.B. "27"/"Heimfeld" fürs Heimtrikot. Dafür in Medusa Admin
  unter dem Produkt → Metadata `default_rueckennummer`/`default_rueckenname` setzen (gleiches
  Prinzip wie `material`/`manufacturer` oben) - siehe
  `MedusaProduct.defaultRueckennummer()`/`defaultRueckenname()`. Ohne diese Metadata bleiben
  die Felder wie bisher leer.

  Diese Metadata wandert unverändert von Cart-Item zu Order-Item durch (Medusas eigene
  `completeCartWorkflow`) und erscheint:
  - im Warenkorb des Kunden (`cart.html`) und in der Bestellbestätigungsmail, zur eigenen
    Kontrolle vor/nach dem Kauf. Im Warenkorb zeigt ein wirklich personalisiertes Teil dabei
    auch gleich sein eigenes Bild (z.B. die Rückseite mit "LIVE IM FELD") statt des normalen
    Vorderseiten-Fotos - andere Varianten desselben Produkts (z.B. "Spezial Flock", auch wenn
    die ihr eigenes Bild in Medusa hat) bleiben unverändert beim normalen Foto, da es nur auf
    `personalizationLabel() != null` ankommt, nicht darauf, ob irgendeine Variante ein eigenes
    Bild hat (siehe `MedusaCart.LineItem.previewImageUrl()`) - kein zusätzlicher Medusa-Call
    nötig, das Produkt samt Varianten-Bildern ist für die Mengenbegrenzung ohnehin schon
    geladen (`StorefrontController.addCartProductDetails()`).
  - auf der **Vorbestellungen**-Seite (`/admin/vorbestellungen`) für die Person, die das
    Trikot flockt - dort bleibt ein personalisiertes Teil immer eine eigene Zeile/einen
    eigenen Eintrag (z.B. "1x M (Nr. 10 – Mustermann)"), auch wenn ein zweites Teil
    zufällig dieselbe Größe hat; nur unpersonalisierte Teile werden weiter zu "2x M" o.ä.
    zusammengefasst.

  Medusa selbst merged zwei Warenkorb-Positionen nur dann zu einer Zeile mit addierter
  Menge, wenn Variante UND Metadata exakt übereinstimmen (verifiziert gegen
  `getLineItemActionsStep`) - zwei Trikots gleicher Größe mit unterschiedlichem Namen
  bleiben deshalb automatisch zwei getrennte Positionen.

### Pro-Varianten-Bild + Live-Vorschau (Trikot-Rückseite)

Jede Trikot-Variante bekommt in Medusa Admin ihr **eigenes Bild** (Variante öffnen →
"Media") - z.B. zeigt "Spezial Flock" direkt das fertige Flock-Design, "Personalisierte
Nummer / Name" die leere Vorlage (nur das fest aufgedruckte "LIVE IM FELD" oben, **nicht**
personalisierbar, nur Teil der Vorlage). Medusa unterstützt das nativ pro Variante
(`variant.images`/`variant.thumbnail`, verifiziert gegen `@medusajs/product`s Datenmodell -
keine Krücke über Produkt-Metadata o.ä.).

Die Produktbilder teilen sich dafür in zwei Gruppen, nach einer einfachen Regel: Ist ein
Bild im Medusa Admin als Bild einer (oder mehrerer) bestimmter Variante(n) zugewiesen? Ja
→ wird es nur gezeigt, während genau diese Variante gewählt ist. Nein → wird es immer
gezeigt, egal welche Variante gewählt ist. Für das Trikot heißt das z.B.: Vorderseite und
Beispiel-Rückseite (keiner Variante zugewiesen) bleiben immer sichtbar, dazu kommt -
solange ausgewählt - das eine Bild der gerade gewählten Kombination (z.B. "Spezial Flock"
in Größe M). Wechselt die Auswahl, verschwindet das alte Varianten-Bild wieder und das
neue erscheint, die allgemeinen Bilder bleiben unberührt. Hat eine Variante kein eigenes
Bild, bleibt es unverändert bei den allgemeinen Bildern (zero Verhalten für jedes andere
Produkt ohne Pro-Varianten-Bilder). Siehe `MedusaProduct.genericImages()` (die allgemeinen,
immer gezeigten Bilder), `variantOnlyImageUrls()` (einer Variante eigene, dort noch nicht
enthaltene Bilder) und `updateGallery()` in `shop.js`, das die Thumbnail-Leiste bei jeder
Auswahländerung aus beiden zusammensetzt.

**Eine Ausnahme, zwingend nötig wegen zweier Medusa-Eigenheiten (2.18.0), wichtig für
dieses Feature:** Das **erste Bild der allgemeinen Galerie** (Rang 0, z.B. die Vorderseite)
wird NIE ausgeschlossen, selbst wenn es laut API irgendeiner Variante "gehört":
1. Im Medusa Admin lässt sich einer Variante nur ein Bild zuweisen, das vorher bereits im
   allgemeinen "Media"-Bereich DES PRODUKTS hinzugefügt wurde - eine Variante kann nie ein
   Bild bekommen, das nicht auch Teil der allgemeinen Galerie ist. Ohne diese Ausnahme würde
   dadurch am Ende JEDES Varianten-Bild als "doch schon allgemein vorhanden" ausgeschlossen
   und nie als exklusiv gezeigt - das Feature wäre wirkungslos.
2. Dazu kommt ein bestätigter Medusa-Bug: Die `variants.images`-Relation liefert über
   Admin- UND Store-API grundsätzlich IMMER zusätzlich das erste/Rang-0-Bild der
   allgemeinen Galerie mit zurück, für jede Variante - auch für Varianten ganz ohne eigene
   Medien-Zuweisung. Direkt gegen die `product_variant_product_image`-Tabelle verifiziert:
   für eine unberührte Variante existiert dort keine einzige Zeile, trotzdem taucht das Bild
   in der API-Antwort als "eigenes" Bild dieser Variante auf; unabhängig vom `thumbnail`-Feld
   des Produkts. Das ist NICHT derselbe (bereits gefixte) Dashboard-Bug aus
   [medusajs/medusa#15061](https://github.com/medusajs/medusa/issues/15061) (dort ist nur
   der Variantmedien-Bearbeiten-Dialog im Dashboard betroffen, nicht die eigentliche
   API-Antwort), sondern ein eigener, soweit ersichtlich nicht gemeldeter Bug - dadurch lässt
   sich bei genau diesem einen Bild ohnehin nie zuverlässig zwischen echter und
   bug-bedingter Zuweisung unterscheiden.

In der Praxis bedeutet das: das Bild, das immer gezeigt werden soll (z.B. die Vorderseite),
muss als **erstes** Bild im allgemeinen Produkt-Media stehen (Reihenfolge per
Drag-and-drop im Medusa Admin). Jedes weitere Bild kann frei einer oder mehreren Varianten
exklusiv zugewiesen werden. Außerdem wichtig: Das Feld muss als `+variants.images.url`
angefragt werden (nicht nur `+variants.images`) - ohne das `.url` liefert die Store-API für
dieses Feld überhaupt nichts zurück (direkt gegen die rohe API-Antwort verifiziert), was
ursprünglich dazu führte, dass trotz korrekt im Admin zugewiesenem Varianten-Bild auf der
Produktseite immer alle Bilder angezeigt wurden (siehe `MedusaStoreClient.getProduct()`).

**Kein "Sprung" beim Laden der Seite:** Hat die beim Laden standardmäßig vorausgewählte
Kombination (bei zwei Optionen: jeweils der erste Wert jeder Gruppe nach Admin-Rang, siehe
oben) selbst ein eigenes Bild (z.B. weil "Ohne Flock" vor "Spezial Flock" einsortiert ist
und eine eigene Rückseite hat), wird dieses Bild direkt serverseitig als Titelbild
gerendert (`MedusaProduct.initialCoverImageUrl()`/`defaultVariant()`), statt es erst nach
dem Laden per JavaScript einzutauschen - sonst sähe man kurz das allgemeine Vorderseiten-Bild
aufblitzen, bevor es sofort durch das Varianten-Bild ersetzt wird. `defaultVariant()`
bildet dafür exakt dieselbe Vorauswahl-Logik nach, die product-detail.html/shop.js für die
Radiobuttons selbst verwenden (ansonsten entstünde hier ein neuer, umgekehrter Mismatch).

Während der Kunde Rückennummer/Name eintippt, erscheint die Live-Vorschau **direkt auf
diesem Bild** (nicht mehr separat darunter) - reines Frontend, kein Server-Rendering,
aktualisiert sich bei jedem Tastendruck. Sie erscheint dabei ausschließlich, während auch
wirklich das eigene Bild der gewählten Variante angezeigt wird (nicht z.B. das allgemeine
Vorderseiten-Foto, das stattdessen angezeigt würde, falls für eine personalisierbare
Variante noch kein eigenes Bild in Medusa hinterlegt ist) - siehe `updateSelection()` in
`shop.js`.

- **Die Rückennummer** wird aus einzelnen Ziffern-Bildern zusammengesetzt
  (`static/img/trikot/zahlen/0.png` … `9.png`, je eine PNG mit der speziellen Textur-Füllung
  - deshalb Bilder statt normaler Schrift), horizontal aneinandergereiht.
- **Der Name** wird dagegen als echter Text gerendert (Schriftart "Anton",
  `static/fonts/Anton-Regular.ttf`, Farbe `#D9B974`), nicht als Bild - funktioniert also für
  jeden beliebigen eingetippten Namen. Die Schriftgröße ist standardmäßig fix (7.2cqw,
  dieselbe Größe wie bisher), schrumpft aber automatisch (`fitTrikotPreviewName()` in
  `shop.js`), sobald der Name sonst breiter würde als die Rückennummer. Die maximale
  Textbreite ist dabei fest die Breite von **zwei** Nummern-Ziffern, nicht einer - auch
  bei einer einstelligen Rückennummer darf der Name also so breit wie zwei Ziffern werden
  (entspricht dem echten Trikot-Artwork), nicht nur so breit wie die eine tatsächlich
  angezeigte Ziffer. In der Praxis wird dafür die Breite der aktuell angezeigten Ziffer(n)
  gemessen (abhängig von echten Font-Metriken) und bei nur einer Ziffer auf zwei
  hochgerechnet, statt die Vorlage für zwei Ziffern separat zu messen.

Die genaue Position/Größe von Nummer und Name (`.trikot-preview-number`/`.trikot-preview-name`
in `shop.css`, positioniert über `.detail-media`) wurde nicht geschätzt, sondern durch
Pixel-Diff eines echten Beispiel-Renders gegen die leere Vorlage (beide 1200×1200) ermittelt
und gegen mehrere Testfälle (ein- und zweistellige Nummer, kurzer/langer Name, mit und ohne
eigenes Varianten-Bild) mit Playwright verifiziert. `.detail-media` ist bereits quadratisch
(`aspect-ratio: 1`) - passend zu den 1200×1200-Vorlagen; ein Varianten-Bild mit anderem
Seitenverhältnis würde die Overlay-Prozentwerte verschieben.

**Wichtig:** Das ist eine Vorschau fürs Kauferlebnis (Kunde prüft Rechtschreibung/Nummer),
kein druckfertiges Artwork - die tatsächliche Flock-Produktion macht weiterhin die Person,
die die Bestellung anhand der `rueckennummer`/`rueckenname`-Metadata (siehe oben,
Vorbestellungen-Seite) umsetzt. Die Overlay-Positionierung selbst bleibt auf dieses eine
Trikot-Layout kalibriert - ein zweites personalisierbares Produkt mit anderem
Rückseiten-Layout bräuchte eine eigene Kalibrierung (das Bild selbst kommt aber jetzt
korrekt aus Medusa statt hart codiert zu sein).

Ändert der Kunde die Größe/Ausführung-Auswahl (nicht beim Eintippen von Rückennummer/Name
oder bei der Mengenauswahl), scrollt das Produktbild automatisch wieder in den sichtbaren
Bereich (`.detail-media.scrollIntoView(...)` in `shop.js`) - gerade auf dem Handy ist die
Options-Auswahl oft weiter unten auf der Seite, ohne das müsste man nach jeder Auswahl
manuell wieder hochscrollen, um das aktualisierte Bild/die Vorschau überhaupt zu sehen.

### "Personalisierbar"-Badge in der Übersicht

Hat ein Produkt mindestens eine Variante mit dem Options-Wert `Personalisierte Nummer /
Name`, zeigt die Produktübersicht (`/`) dafür einen "Personalisierbar"-Badge, genau wie
den bestehenden "Vorbestellung"-Badge (`MedusaProduct.isPersonalizable()`,
`home.html`). Eine reine Größen-Option zählt nicht - nur der Options-Wert, der auch die
Rückennummer/Name-Felder auslöst (siehe `Variant.needsPersonalization()` oben).

## Zweites Produktbild beim Hover

Hat ein Produkt mindestens zwei Bilder, zeigt die Produktübersicht (`/`) beim
Hover/Fokus über die Karte das zweite Bild an (reines CSS, kein JavaScript - siehe
`.card-media-img-hover` in `shop.css` und `MedusaProduct.secondImageForCard()`). Die
Reihenfolge der Bilder im Medusa Admin (Produkt → Media) bestimmt, welches Bild das ist.

Das zweite Bild bekommt dabei bewusst `object-fit: cover` (statt `contain` wie sonst
überall) und eine eigene Hintergrundfarbe (`#f6f4f0`, dieselbe wie `.card-media` selbst):
ohne das schimmerte das erste Bild durch, sobald das zweite Bild transparente Ränder hat
(z.B. weil es ein anderes Seitenverhältnis hat oder als PNG mit Alphakanal exportiert
wurde) - mit einer absichtlich transparenten Testdatei via Playwright nachgestellt und
verifiziert, dass an denselben Stellen jetzt die Hintergrundfarbe statt des ersten Bildes
erscheint. Zeigt das zweite Bild das Produkt dann immer noch kleiner/mit mehr Leerraum
als das erste, liegt das am Foto selbst (z.B. weiter herausgezoomt) - das lässt sich nur
durch einen enger zugeschnittenen Upload im Medusa Admin beheben, nicht per CSS.

## Hover-Zoom auf dem Produktbild

Auf der Produktdetailseite vergrößert sich das Hauptbild beim Drüberhovern (nur Desktop mit
Maus, `@media (hover: hover) and (pointer: fine)` in `shop.css` - ein Touchscreen hat kein
echtes Hover, der Zoom würde sonst nach einem Tap einfach vergrößert hängen bleiben, ohne
Möglichkeit, per "Mauszeiger" wieder wegzubewegen). Gezoomt wird dabei genau auf die Stelle,
an der sich der Mauszeiger gerade befindet - `shop.js` setzt bei jeder `mousemove` über
`.detail-media` das `transform-origin` des Bilds auf die relative Cursor-Position (in %),
`.detail-media`s eigenes `overflow: hidden` (siehe `.card-media`/`.detail-media`/`.line-photo`
weiter oben) schneidet das vergrößerte Bild dabei sauber auf den Rahmen zu, statt über die
Seite hinauszulaufen. Funktioniert unabhängig vom Kaufformular (auch für ein Produkt ganz
ohne Varianten) und übersteht jeden Varianten-/Bildwechsel, weil `#product-photo` dabei nie
neu erzeugt wird, nur sein `src` ändert sich (siehe `updateGallery()`).

## Styles von goa_webapp

Zwei getrennte Mechanismen, je nachdem wie oft sich die Sache ändert:

**`static/css/style.css` und `static/fonts/Brugty.ttf`** sind **deploy-zeit-synchronisierte
Kopien** aus goa_webapp (siehe Konzept-Diskussion "Option B") - sie definieren nur, *wie*
eine Reihe CSS-Variablen (`--color-*`, `--font-*`, `--box-radius`, `--pill-radius`,
`--bg-image`) benutzt werden, und ändern sich selbst selten (neue CSS-Komponente, neue
Schriftdatei). Neu ziehen mit:

```bash
./scripts/sync-styles.sh                                   # von https://heimfeld.life
SOURCE=file:///pfad/zu/goa_webapp/src/main/resources/static ./scripts/sync-styles.sh  # lokal
```

Danach `git diff` prüfen und committen.

**Die tatsächlichen *Werte*** dieser Variablen (welche Farben, welches der beiden
Font-Paare Brugty/Poppins vs. Bebas Neue/Oswald, Hintergrundbild, Logo) sind bei goa_webapp
**pro aktueller Edition** aus der Datenbank und ändern sich viel öfter (jedes neue "Jahr").
Dafür gibt's **keinen** Sync-Schritt mehr: `GoaWebappBrandingClient` holt sich
`GET /api/branding` von goa_webapp (`GOA_WEBAPP_URL`, siehe `.env.example`) live beim Start
und danach alle `BRANDING_REFRESH_INTERVAL_MS` (Default 5 Min.) erneut, cached das Ergebnis
im Speicher und rendert `fragments/head.html`/`fragments/nav.html` direkt damit - keine
manuelle Aktion nötig, wenn sich bei goa_webapp die Edition ändert. Ist goa_webapp gerade
nicht erreichbar, bleibt der zuletzt bekannte Stand (oder ein eingebauter generischer
Fallback, vor dem allerersten erfolgreichen Abruf) aktiv, statt dass die Seite kaputtgeht.

**Wichtig für den Server**: `GOA_WEBAPP_URL` zeigt standardmäßig auf goa_webapps
Container-Namen im gemeinsamen `proxy`-Netzwerk (kein Umweg über Caddy/TLS für einen
Server-zu-Server-Call), **nicht** auf die öffentliche Domain. Damit die darin enthaltenen
Hintergrundbild-/Logo-URLs trotzdem korrekt auf `https://heimfeld.life/...` zeigen (statt
auf die interne Container-Adresse, die der Browser der Besucher*innen nie erreichen kann -
derselbe Fehler wie der `localhost:9000`-Bug bei Medusa), **muss** `APP_BASE_URL` in
goa_webapps eigener `.env` auf `https://heimfeld.life` gesetzt sein. Prüfen mit:
```bash
docker compose -f /opt/life_webapp/docker-compose.yml run --rm app env | grep APP_BASE_URL
```

`shop.css` enthält nur die shop-eigenen Komponenten (Produktraster, Warenkorb,
Rechtstexte) und baut auf denselben CSS-Variablen auf.

## Lokale Entwicklung

Voraussetzung: Postgres läuft, eine Datenbank für dieses Projekt existiert, und ein
Medusa-Backend läuft erreichbar unter `MEDUSA_STORE_API_URL` (siehe
`goa_webapp_shop_admin`).

```bash
createdb goa_webapp_shop   # einmalig
export MEDUSA_PUBLISHABLE_API_KEY=pk_...   # aus dem Medusa Admin: Settings > API Key Management
mvn spring-boot:run
```

Admin-Bereich: `http://localhost:8080/admin` (Standard-Login `admin`/`admin`, über
`ADMIN_USERNAME`/`ADMIN_PASSWORD` änderbar).

## Deployment

`docker-compose.yml` geht von **zwei unterschiedlichen** Docker-Netzwerken aus - Caddys
Netzwerk und das Netzwerk, auf dem goa_webapps Postgres-Container sitzt, sind auf dem
Server i.d.R. NICHT dasselbe. Beide Netzwerknamen herausfinden mit:

```bash
docker inspect <goa_webapp-app-container> \
  --format '{{range $n,$c := .NetworkSettings.Networks}}{{$n}}{{"\n"}}{{end}}'
docker inspect <goa_webapp-db-container> \
  --format '{{range $n,$c := .NetworkSettings.Networks}}{{$n}}{{"\n"}}{{end}}'
```

Den Caddy-Netzwerknamen als `PROXY_NETWORK_NAME`, den Postgres-Netzwerknamen als
`DB_NETWORK_NAME` in `.env` setzen (siehe `.env.example`). `SHOP_DB_HOST` ist dabei der
**Containername** des Postgres-Containers (z.B. `life_webapp-db-1`, per `docker ps`
ermitteln), keine Compose-Service-Alias - dieses Projekt ist nicht Teil von goa_webapps
eigener `docker-compose.yml`. Einmalig auf dem geteilten Postgres-Container eine eigene
Datenbank für dieses Projekt anlegen (Befehl in `.env.example`).

Neuer Caddy-Block, z.B.:

```caddy
shop.heimfeld.life {
    encode zstd gzip
    reverse_proxy shop-app:8080
}
```

### Troubleshooting Ersteinrichtung/Neuaufsetzen

Siehe [goa_webapp_shop_admin's README](https://github.com/JulianVor/goa_webapp_shop_admin#troubleshooting-ersteinrichtungneuaufsetzen)
für die beim ersten Deploy aufgetretenen Stolperfallen beim Anlegen von
User/Datenbank auf dem gemeinsamen Postgres-Container (echten Superuser/DB-Namen
ermitteln statt raten, `CREATE USER`/`CREATE DATABASE` nie im selben `-c`) - gilt hier
genauso für `SHOP_DB_USER`/`SHOP_DB_NAME`.

## Offene Punkte / nächste Schritte

- **Zahlung**: `/kasse` führt durch Adresse → Versandart → Bestellübersicht + Zahlung
  (eingebettetes Stripe Payment Element, siehe `checkout.html`). Die Bestellübersicht vor
  der Zahlung zeigt Artikel, Lieferadresse, Versandart und die Kostenaufschlüsselung mit
  je einem "ändern"-Link zurück zum jeweiligen Schritt (`/kasse?step=adresse` bzw.
  `?step=versand`), der die bereits eingegebenen Daten vorausfüllt bzw. die zuvor gewählte
  Versandart vorauswählt. Die Bestellung wird erst nach erfolgreicher Zahlung angelegt
  (`/kasse/erfolg`). Publishable Key und Provider-ID
  kommen aus `STRIPE_PUBLISHABLE_KEY`/`STRIPE_PROVIDER_ID` - der Secret Key liegt nur
  in `goa_webapp_shop_admin` (`STRIPE_API_KEY`), siehe dessen README für die
  Webhook-Einrichtung. Versandarten/-zonen müssen im Medusa Admin konfiguriert sein
  (Settings → Locations → Shipping Options), sonst zeigt der Versand-Schritt keine
  Optionen an. Enthält ein Warenkorb Artikel aus mehreren Shipping Profiles (siehe
  `pickup_only` oben), zeigt der Versand-Schritt eine eigene Versandart-Auswahl pro
  Profile statt nur einer.
- **Bestellbestätigung per Mail**: wird nach erfolgreicher Zahlung automatisch an die
  beim Checkout angegebene Adresse verschickt (siehe `OrderMailService`), über
  `MAIL_HOST`/`MAIL_USERNAME`/`MAIL_PASSWORD`/`MAIL_FROM` (gleiches SMTP-Setup wie
  goa_webapp's Newsletter, z.B. Brevo). Ohne `MAIL_HOST` wird die Mail übersprungen
  und nur eine Warnung geloggt - der Checkout selbst schlägt dadurch nie fehl.
  Betreff/Inhalt sind unter **Admin → Bestellbestätigung** (`/admin/bestellbestaetigung`)
  mit demselben Rich-Text-Editor + Live-Vorschau editierbar wie goa_webapp's Newsletter-
  Bestätigungsmail (inkl. Hintergrundbild der aktuellen Edition, sofern gesetzt). Dort
  gibt es auch einen "E-Mail Versand testen"-Button, der eine Beispielmail über die
  echte SMTP-Verbindung an `MAIL_FROM`/`MAIL_USERNAME` verschickt - nützlich zur Fehlersuche,
  wenn Bestellbestätigungen nicht ankommen: ein Fehlschlag zeigt die genaue SMTP-
  Fehlermeldung direkt im Admin an (zusätzlich mit vollem Stacktrace im Server-Log, siehe
  `OrderMailService.sendTestMail()`), statt nur eine stille Warnung zu loggen wie der
  normale Versand nach einer Bestellung.
  `{{bestellnummer}}` wird durch die Bestellnummer ersetzt, `{{bestellungen}}` durch
  eine Tabelle mit den bestellten Artikeln, Mengen und Preisen, separat ausgewiesenen
  Versandkosten und der Gesamtsumme.
- **Produkte anlegen**: passiert ausschließlich im Medusa Admin Dashboard, nicht hier.
- Wartungsmodus ist standardmäßig **an** - im eigenen Admin-Bereich ausschalten, sobald
  Produkte in Medusa stehen.

## Rechtskonformität (DE/EU)

Umgesetzt für den Verkaufsstart (siehe das Analyse-Dokument "Rechtskonformität
Festivalshop" für den vollständigen Hintergrund):

- **Checkout**: finaler Button heißt "Zahlungspflichtig bestellen" (§312j BGB), eine
  Pflicht-Checkbox "Ich akzeptiere die AGB ..." (mit Links zu AGB/Widerrufsbelehrung)
  muss angehakt sein, bevor der Browser das Zahlungsformular überhaupt absendet. Unter
  **Admin → Einstellungen → Versand & Checkout-Hinweise** lässt sich ein Hinweistext zu
  Lieferbeschränkungen/Zahlungsmitteln pflegen, der am Anfang des Checkouts erscheint.
- **Verkäuferdaten**: strukturierte Felder (Firmenname, Anschrift, Rücksende-E-Mail)
  unter **Admin → Einstellungen → Verkäuferdaten** - werden ins Muster-Widerrufsformular
  und die Bestellbestätigungsmail eingesetzt, statt nur im Impressum-Fließtext zu stehen.
- **Rechtstext-Versionierung**: `ShopSettingsService` zählt beim Speichern automatisch
  eine Versionsnummer + Datum hoch, sobald sich AGB- oder Widerruf-Text ändern
  (`ShopSettings.agbVersion`/`widerrufVersion` + die zugehörigen `*VersionDate`-Felder).
  Jede Bestellbestätigungsmail zeigt, welche Fassung zum Bestellzeitpunkt galt.
- **Elektronischer Widerruf** (§356a BGB, Pflicht seit 19.06.2026): öffentliches Formular
  unter `/widerruf-erklaeren` (Name, Bestellreferenz, E-Mail, optionale Notiz) - legt einen
  `WithdrawalRequest`-Datensatz an, schickt sofort eine Bestätigung an die Kundin/den
  Kunden (mit allen Angaben zur eigenen Dokumentation) und eine Benachrichtigung an
  `contactEmail`. Dauerhafter Footer-Link "Vertrag widerrufen". Unter **Admin →
  Widerrufe** (`/admin/widerrufe`) gibt es die Worklist mit manuellem Status-Umschalter
  (neu/bearbeitet) - die eigentliche Stornierung/Rückerstattung passiert bewusst manuell
  im Medusa Admin + Stripe Dashboard, nicht automatisiert (Medusa bleibt vanilla, siehe
  Architektur oben).
- **Bestellbestätigungsmail**: hängt unterhalb des admin-editierbaren Textes automatisch
  einen festen Block an (Verkäuferangaben, Zahlungsstatus - siehe
  `OrderMailService.legalFooterHtml()`). AGB, Widerrufsbelehrung und Muster-Widerrufsformular
  kommen zusätzlich als eigene PDF-Dateien im Anhang, live aus dem admin-gepflegten Text
  und den Versionsständen erzeugt (`LegalDocumentPdfService`, per openhtmltopdf+jsoup -
  das rich-text-editor-HTML ist nicht zwingend wohlgeformtes XML, jsoup räumt es vorher auf).
  Für einen absoluten Link zur elektronischen Widerrufserklärung in der Widerrufsbelehrung-PDF
  `SHOP_BASE_URL` setzen (sonst wird der Link weggelassen). Die Docker-Runtime braucht dafür
  mindestens eine echte Schriftart (`fontconfig`/`ttf-dejavu` im Dockerfile) - Alpine liefert
  von Haus aus keine mit, und PDFBox braucht eine zur Glyphen-Substitution.
- **Muster-Widerrufsformular**: eigene Seite `/muster-widerrufsformular` mit dem
  gesetzlichen Text und den strukturierten Verkäuferdaten eingesetzt.
- **"Versand und Abholung"**: eigene Seite `/versand-und-abholung` mit live aus Medusa
  geladenen Versandoptionen (Preis) plus Admin-Freitext für Lieferzeiten/Abholinfo
  (**Admin → Einstellungen → Versand & Checkout-Hinweise**).
- **Produktseite**: zeigt SKU/Artikelnummer (natives Medusa-Variantenfeld `sku`) und
  Material/Hersteller aus Metadata (`metadata.material`/`metadata.manufacturer`), sowie
  bei `pickup_only`-Produkten einen konkreten Abholzeitraum statt nur des Badges, wenn
  `metadata.pickup_start`/`pickup_end` gesetzt sind (gleiches Metadata-Prinzip wie
  `preorder`/`preorder_deadline`/`pickup_only` oben).
- **Bewusst nicht umgesetzt** (siehe Analyse-Dokument für die Begründung): keine
  automatisierte PDF-Rechnungserstellung, kein eigener Medusa-Endpunkt für den Widerruf,
  kein Cookie-Banner (kein nicht-essenzielles Tracking im Shop gefunden).
- **Preishistorie für "X % reduziert"-Badges** (§11 PAngV): Der Shop führt eine eigene,
  von Medusas Price Lists unabhängige Preishistorie (`PriceObservation`/
  `PriceHistoryService`) - Medusas eigenes "original_amount" ist nur, was ein Admin
  eingetragen hat, kein Beleg dafür, dass dieser Preis je tatsächlich verlangt wurde, und
  taugt daher allein nicht als rechtssicherer Vergleichspreis. Einmal täglich (und sofort
  beim Start) wird für jede Variante der aktuelle Preis geloggt, aber nur wenn er sich seit
  dem letzten Log-Eintrag geändert hat. Die "−X %"-Badge auf Produktkarte/Produktseite
  erscheint nur noch, wenn der aktuelle Preis **nachweislich unter dem niedrigsten in den
  letzten 30 Tagen tatsächlich im Shop verlangten Preis** liegt (`PriceDisplay`,
  `PriceHistoryService.lowestPriceLast30Days`) - nicht mehr automatisch, sobald in Medusa
  eine Price List mit höherem "original_amount" hinterlegt ist.
  **Konkrete Folge:** Für ein Produkt, das im Shop selbst nie zu einem höheren Preis
  gelistet war (z.B. nur vor Ort beim Festival teurer verkauft, nie online), verschwindet
  die Badge direkt nach diesem Deploy - es gibt noch keine echte, im Shop nachverfolgte
  Preissenkung, auf die sie sich stützen könnte. Sobald ein Preis im Shop echt einmal
  angehoben und wieder gesenkt wird, erscheint die Badge automatisch und korrekt wieder,
  ganz ohne Admin-Eingriff - einfach den Preis in Medusa ändern. Es gibt aktuell keine
  Admin-Oberfläche, um die geloggte Preishistorie selbst einzusehen (nur in der Datenbank,
  Tabelle `price_observation`).

## Vorbestellungen / Bestellungen-Export

Zwei unterschiedliche Bedürfnisse, zwei unterschiedliche Lösungen:

- **Bestellungen für die Buchhaltung**: braucht keinen eigenen Code - Medusa selbst kann das
  schon. Im Medusa Admin Dashboard unter **Orders** gibt es eine eingebaute Export-Funktion
  (Filter nach Zeitraum/Status, dann Download als CSV). Da es rein um Medusas eigene
  Bestelldaten geht, gibt es keinen Grund, das hier zu duplizieren ("Medusa bleibt vanilla").
- **Vorbestellungen fürs Festival** (**Admin → Vorbestellungen**, `/admin/vorbestellungen`):
  das kann Medusas Export nicht leisten, weil es shop-eigene Logik braucht (welche Artikel
  `pickup_only` sind, siehe `MedusaProduct.isPickupOnly()`) - deshalb eigener Code
  (`MedusaAdminClient`/`AdminExportController`). Die Seite zeigt eine Zeile pro noch nicht
  abgeholter Bestellung (Bestellnummer, Name, Produkt, Größen als "2x M, 3x XL" - eine
  Bestellung mit mehreren Größen bekommt also nur eine Zeile, keine pro Größe), mit einem
  Button darüber für denselben Inhalt als CSV-Download (`/admin/export/abholung.csv`). Über
  den Button "Als fertig markieren" (mit Ja/Nein-Bestätigung) in jeder Zeile lässt sich eine
  Bestellung direkt hier abhaken - das ruft Medusas eigene Fulfillment-API auf
  (`POST /admin/orders/{id}/fulfillments`, `MedusaAdminClient.fulfillItems()`) und markiert
  die offenen Pickup-Positionen dort als erfüllt, genau wie ein Admin es sonst händisch im
  Medusa Admin Dashboard tun würde. Bewusst **kein** eigener "erledigt"-Status in
  goa_webapp_shop: Medusas Fulfillment-Status bleibt die einzige Quelle der Wahrheit, damit
  diese Seite und der Medusa Admin nie auseinanderlaufen können. Eine Zeile verschwindet
  entsprechend von selbst, sobald alle Pickup-Positionen der Bestellung - hier oder direkt im
  Medusa Admin - als erfüllt markiert werden, oder die ganze Bestellung storniert wird.

  Braucht einen Medusa **Secret API Key** (Admin Dashboard: Settings → API Key Management →
  Secret API Keys - nicht den Publishable Key, der ist store-seitig und reicht dafür nicht)
  als `MEDUSA_ADMIN_API_KEY`. Secret API Keys akzeptiert Medusa ausschließlich per HTTP Basic
  Auth, nicht als Bearer-Token (verifiziert gegen `@medusajs/framework`s
  `authenticate-middleware.js`) - `MedusaAdminClient` setzt den Header dafür schon richtig.
