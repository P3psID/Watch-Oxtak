# WatchAI — point d'avancement (watchface + webview-test)

Document de passation pour une autre IA. Rédigé le 2026-12-07. Langue de travail avec l'utilisateur : **français**.
Les dossiers de code sont dans `C:\Users\hugo2\Oxtak\WatchAI\` (ce n'est PAS un dépôt git : rien n'est versionné ni commité).

---

## 1. Objectif et contexte

Faire utiliser **Grok** (xAI) sur une **montre Android** (« Joystar AI S11 »), pour une démo au CES de Las Vegas à court terme,
mais avec une vision **produit long terme** (plusieurs utilisateurs). Le produit voulu a **3 états d'écran** :

1. **Rien** : écran éteint.
2. **Watchface** : au réveil, un cadran maison s'affiche (style LCD rétro à segments blancs sur fond noir).
3. **Grok** : un glissement vers le haut (ou un appui long) déverrouille et lance l'app Grok. À chaque réveil on revient à l'état 2.

L'utilisateur veut **apprendre** (expliquer le « pourquoi » avant de coder), répond en français, et veut le travail **ordonné par risque**.

### Décisions déjà prises (ne pas reproposer les pistes écartées)

| Piste | Statut | Pourquoi |
|---|---|---|
| Installer l'app **Grok Bot** (APK du téléphone) sur la montre | **Abandonnée** | L'APK embarque un contrôle de licence Google Play (PairIP, `LicenseActivity`) : « Something went wrong. Check that Google Play is enabled ». Contourner = patcher une protection : on ne le fait pas. |
| Installer Google Play services / Play Store en apps système sur la montre | **Abandonnée** | Techniquement réussi (priv-app, XML de permissions, correctifs de crash), mais **non industrialisable**. La montre a été **reflashée** pour tout nettoyer. |
| Firefox sur la montre | **Abandonné** | Ne laisse qu'environ 250 Mo de RAM ; remplacé par notre propre WebView. |
| Interface maison sur l'API xAI (facturation par client = serveur à nous, ou clé fournie par l'utilisateur) | **Mise de côté** | Étudiée le 2026-12-01/02, écartée « pour l'instant ». |
| Relais / recopie d'écran (scrcpy) / serveur distant | **Abandonné** | L'utilisateur a demandé de ne plus les proposer. |
| **WebView plein écran sur grok.com + couche CSS/JS injectée** | **Piste retenue** (projet `webview-test`) | Grok (le chatbot web), pas Grok Bot (l'agent) : aucune API Grok Bot n'existe. |

Conséquence produit à garder en tête : **Grok ≠ Grok Bot** (pas d'agent cloud). Les conditions d'utilisation de grok.com pour un usage embarqué
**n'ont pas été vérifiées** (point ouvert).

---

## 2. Matériel et environnement

### La montre cible : Joystar AI S11
- Android **13** (SDK 33), **arm64**, **1,9 Go de RAM**, 4 cœurs à 1,5 GHz max, ~8 Go libres.
- Firmware `Joystar_AI_S11_V1.0_25112026`. Launcher `com.android.launcher3`.
- **WebView 109** (`com.android.webview` 109.0.5414.123) : **très ancienne** (Chromium 109), cause de plusieurs soucis (voir §5).
- **Aucun** service Google, navigateur, store ni app tierce.
- Écran : la page web voit un viewport d'environ **328 × 399 px CSS**, densité 1,125 (capture d'écran 368 × 448).
- Wi-Fi : fonctionne.
- Version de WebView, `adb root`, etc. : à revérifier en cas de doute avec `getprop` / `dumpsys`.

### Règles de sécurité adb (IMPORTANT)
- La Joystar a le numéro de série adb **`0123456789`**. **Toujours** `adb -s 0123456789 ...`.
- Une autre montre, **`oxtak`** (série `0123456789ABCDEF`, Android 12), appartient à **un autre projet** : **ne jamais y toucher**.
  Attention : son numéro **commence par** celui de la Joystar ; n'utiliser que le numéro exact et complet de la Joystar.
- adb : `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`.
- Une autre montre, l'ancienne **O8** (`O826052107`, Android 8.1, MediaTek) sert encore de banc d'essai ponctuel pour la watchface (verrouillage d'écran désactivé dessus).

### Incident matériel en cours (pour information)
Une **deuxième Joystar** (même ROM) n'a pas pu être reflashée : la liaison USB a décroché pendant un flash avec l'outil ASR
(`ASRDOWNLOAD.exe`, mode BootROM `usbdownload`, erreur `-5`), puis Windows ne la reconnaît plus (« Périphérique USB non reconnu »,
code 43) et l'écran reste noir. Hypothèses : batterie vide/chute de tension ou mauvais contact des broches de données. Pistes : charge
longue sur chargeur secteur, un seul essai propre, autre dock ou câble, contacter Joystar pour un mode de téléchargement forcé.
**Ne pas flasher d'initiative** : l'utilisateur flashe lui-même avec son outil. Il n'est pas prudent de flasher la ROM Joystar sur une montre d'un autre modèle,
même si le matériel paraît identique (table de partitions et signature du chargeur de démarrage).
Il reste donc **une seule Joystar fonctionnelle** pour le développement.

---

## 3. Projet A — `watchface` (`C:\Users\hugo2\Oxtak\WatchAI\watchface\`)

### Ce que c'est
Une app Android (Kotlin pur, **sans AndroidX**, package `com.watchai.watchface`, minSdk 27, targetSdk 34, compileSdk 36) qui dessine un cadran
et le place par-dessus l'écran de verrouillage.

### Fichiers (`app\src\main\kotlin\com\watchai\watchface\`)
| Fichier | Rôle |
|---|---|
| `WatchfaceRenderer.kt` (~409 l) | Dessin Canvas dans un repère 368×448 mis à l'échelle : chiffres 7 segments penchés, lettres 5×7 points, batterie, Wi-Fi (4 barres, −1 = pas de Wi-Fi). Aucune police ni image. |
| `WatchfaceState.kt` | `WatchfaceState` + `SystemState.read()` : heure, batterie, Wi-Fi. |
| `WatchfaceView.kt` | `View` qui appelle le renderer. |
| `FaceUpdates.kt` | Rafraîchissement de la vue (minute / état de la batterie / Wi-Fi). |
| `WatchfaceActivity.kt` | **État 2** : plein écran, `setShowWhenLocked(true)`, `singleTask`, `excludeFromRecents`. Glissement vers le haut (≥ 60 dp, ≥ 150 dp/s) ou appui long → `requestDismissKeyguard` → lance l'app cible → `finishAndRemoveTask()`. Le lancement depuis l'arrière-plan passe uniquement par `WatchfaceActivity.show()`. |
| `WakeService.kt` | Service au premier plan : écoute `SCREEN_OFF`/`SCREEN_ON` et relance la watchface. |
| `BootReceiver.kt` | Relance le service après redémarrage. |
| `FaceSettings.kt` | Cible par défaut `ai.x.grok.bot` ; réglable par extra `target`. |
| `WatchfaceWallpaperService.kt` + `res\xml\watchface_wallpaper.xml` | Option A : fond d'écran animé (pas essayé en vrai). |
| `PreviewActivity.kt` | Écran de réglage et d'aperçu ; états forcés par extras `time`, `battery`, `charging`, `wifi`, `w`, `h`. |

### Rendu — validé par l'utilisateur
Style LCD rétro validé (13 et 20 nov.) : date américaine « NOV 13 » (majuscules, sans zéro devant), jour en anglais, **12 h** avec marqueur **A/P**
(à gauche du coin haut-gauche de l'heure, écarté de 12), heure centrée sur l'encre visible, Wi-Fi 4 barres.

### Activer le mode watchface
```
adb -s 0123456789 shell am start -n com.watchai.watchface/.PreviewActivity --ez mode true --es target <paquet_cible>
```
(Le service n'est pas exporté. Pour viser notre WebView : `--es target com.watchai.webtest`.)

### Ce qui a été TESTÉ
- Sur l'**ancienne montre O8 (Android 8.1)**, verrouillage d'écran désactivé, avec `com.watchai.micro` comme cible : les 3 états fonctionnent
  (SCREEN_OFF → watchface lancée sans rallumer l'écran ; rallumage → watchface ; glissement vers le haut ou appui long → app cible ;
  glissements courts, horizontaux ou vers le bas ignorés ; cycles répétés OK).
- Aperçu d'écran du rendu sur un Xiaomi (téléphone de l'utilisateur).

### Ce qui reste À FAIRE / NON TESTÉ
1. **Tout sur la Joystar (Android 13)** : la watchface n'a jamais été validée sur la vraie cible. **Non vérifié** : si elle est actuellement installée sur la montre.
2. **Restrictions de lancement d'activité en arrière-plan d'Android 10+** : le point de risque principal, car l'O8 (8.1) ne les prouve pas. Le seul point à changer si ça bloque est `WatchfaceActivity.show()`
   (autres options : permission d'affichage par-dessus les autres apps, mode kiosque / launcher HOME).
3. Verrouillage **« glisser »** ou **à code** (chemin `requestDismissKeyguard`).
4. Redémarrage (`BootReceiver`), extinction automatique par délai.
5. Android 13 : permission d'exécution `POST_NOTIFICATIONS` pour la notification du service au premier plan ; le type `specialUse` est déclaré mais est un concept d'Android 14 (à vérifier sur API 33).
6. Intégration avec `webview-test` comme cible (`com.watchai.webtest`), et la place de l'app comme launcher par défaut.
7. Le fond d'écran animé (option A) n'a pas été essayé réellement.

---

## 4. Projet B — `webview-test` (`C:\Users\hugo2\Oxtak\WatchAI\webview-test\`)

### Ce que c'est
Une app Android (Kotlin pur, `com.watchai.webtest`, AGP 9.0.1, Gradle 9.1.0, minSdk 27, targetSdk 33, compileSdk 36, Java 17) : une **WebView plein écran sur `https://grok.com`**
avec une **couche de compatibilité et de style injectée à chaque visite**. Seule dépendance : `androidx.webkit:webkit:1.12.1`.

### Construire et installer
```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
cd C:\Users\hugo2\Oxtak\WatchAI\webview-test
.\gradlew.bat assembleDebug
adb -s 0123456789 install -r app\build\outputs\apk\debug\app-debug.apk
adb -s 0123456789 shell am start -n com.watchai.webtest/.MainActivity
```
APK d'environ 2 Mo. Extras possibles : `url` (autre adresse), `overlay` (affiche un bandeau de diagnostic ; **désactivé par défaut**).
Journal : `adb -s 0123456789 logcat -s WebTest`.

### Fichiers
- `app\src\main\kotlin\com\watchai\webtest\MainActivity.kt` (~391 l) :
  - JavaScript, DOM storage, cookies tiers et fenêtres multiples activés (les popups OAuth sont ajoutés comme une WebView par-dessus la page).
  - Débogage WebView activé quand l'app est « debuggable ».
  - **Micro** : `onPermissionRequest` n'accorde que `AUDIO_CAPTURE` à grok.com et x.ai, après la permission Android `RECORD_AUDIO`.
  - **Bords tactiles** : glissement depuis le bord **gauche** = retour (popup, historique, ou accueil) ; depuis le bord **droit** = recharger l'accueil.
  - `onRenderProcessGone` recrée l'activité ; les erreurs SSL sont refusées ; les URLs sont masquées dans les journaux (`?`/`#`).
  - Injection au démarrage du document via `WebViewCompat.addDocumentStartJavaScript` avec une liste d'origines (grok.com, x.ai, x.com, twitter.com ; sous-domaines inclus) ;
    repli sur `evaluateJavascript` dans `onPageStarted` si la fonction n'existe pas.
- `app\src\main\assets\polyfills.js` : ajoute, **seulement s'ils manquent**, ce que la WebView 109 n'a pas :
  `Array.prototype.toSorted/toReversed/toSpliced/with`, typed arrays `toSorted/toReversed`, `Object.groupBy`, `Map.groupBy`, `Promise.withResolvers`,
  `Array.fromAsync`, `String.isWellFormed/toWellFormed`, `URL.canParse`, méthodes de `Set`, `AbortSignal.any`.
  **C'est indispensable** : sans `toSorted`, grok.com affiche « There was an error ».
- `app\src\main\assets\override.css` : style injecté par `adoptedStyleSheets` (contourne la CSP du site).
- `app\src\main\assets\dom-tweaks.js` : repérage par TEXTE (les classes du site sont des hachages atomiques instables `grok-xxxxx`) de ce qu'on ne sait pas cibler en CSS.

### Ce que fait la couche de style (`override.css`)
1. **Animations/transitions coupées** : durées à 0,001 ms, et **pas** `none`, pour que `animationend`/`transitionend` partent quand même (sinon des fenêtres peuvent rester coincées).
2. `backdrop-filter: none` (coûteux).
3. `.wa-hide` (masquage) et `.wa-wrap` (texte « By messaging Grok, you agree to our… » autorisé à passer à la ligne, 11 px) : posés par `dom-tweaks.js`.
4. **Interface simplifiée pour la montre (fait dans la dernière session)**, en CSS pur avec des attributs d'accessibilité, plus stables que les classes :
   ```css
   header button[aria-label*="Grok Bot"],
   header button[aria-label*="Private"],
   form button[data-testid="attach-button"],   /* le « + » des pièces jointes */
   form button[aria-label^="Model:"]            /* choix du modèle, on reste sur « Fast » */
   { display: none !important; }
   div:has(> div > button[aria-label*="open-in-app banner"]) { display: none !important; }  /* bandeau « View in the Grok app » */
   textarea::placeholder { color: transparent !important; opacity: 0 !important; }          /* « Ask anything… (AI Agent) » tronqué */
   [role="list"][aria-label="Suggested"] { display: none !important; }                     /* suggestions */
   ```
   Reste visible : boutons de panneau gauche / recherche / panneau droit, zone de saisie, micro « Dictate » et « Voice mode ». Capturé et vérifié sur la montre.
   **Limite** : les libellés d'accessibilité sont en **anglais** ; si la langue de la montre/du site change, ces règles ne s'appliqueront pas.
5. Le bandeau « View in the Grok app » est masqué en CSS (`:has()` existe depuis Chromium 105) ; `dom-tweaks.js` garde en secours son repérage par texte.

### État fonctionnel observé
- grok.com s'affiche correctement dans la WebView 109 une fois les polyfills posés (aucun crash).
- L'utilisateur s'est **connecté via X** dans la WebView ; après arrêt forcé et relance de l'app, **la session était conservée** (observé le 2026-12-03).
  Non testé : persistance après redémarrage de la montre.
- Temps de chargement : **~17 s à froid** au début ; des mesures plus récentes (relance après arrêt forcé) donnent **34 à 42 s** avant que la zone de saisie soit prête. **Très lent.**
- Le site pèse ~300-480 requêtes / ~1,7 Mo dont 280-400 chunks JS de `cdn.grok.com` : le coût est **l'exécution JavaScript** sur un CPU 4 × 1,5 GHz, pas le réseau.

### Problèmes ouverts (retours de l'utilisateur, par priorité conseillée)
1. **Lenteur générale** (chargement et interactions) : c'est LE problème. Ouvrir les panneaux latéraux et certaines fonctions est « très compliqué et lent ».
   **Correction (7 déc.)** : le **mode vocal et la dictée FONCTIONNENT** (confirmé par l'utilisateur). Ce qu'on a pris pour une panne était la lenteur :
   certains envois ou réponses n'arrivent jamais, probablement des délais dépassés ou des opérations qui n'aboutissent pas sous la charge. Ne pas chercher un bogue de permission micro.
   Pistes d'accélération : voir §8 « Idées d'accélération » ; mesurer avant de changer (temps jusqu'à la zone de saisie, mémoire libre, charge CPU). Non commencé.
3. **Second chargement de page** (« fini » une 2e fois ~14 s après le premier) : inexpliqué.
4. Restreindre la navigation aux domaines de confiance (liens externes) ; vérifier clavier à l'écran et saisie.
5. Vérifier les **conditions d'utilisation** de grok.com pour l'intégration en kiosque.
6. Intégration launcher / watchface (§3), nettoyage éventuel de restes Google sur d'autres montres.

---

## 5. Outils et méthode de debug (réutilisables)

- **Inspection à distance de la WebView** (app « debuggable ») :
  ```
  adb -s 0123456789 shell pidof com.watchai.webtest
  adb -s 0123456789 forward tcp:9222 localabstract:webview_devtools_remote_<pid>
  ```
  puis le protocole Chrome DevTools sur `http://127.0.0.1:9222/json/list`, par WebSocket (**Node 24 a un `WebSocket` intégré** : pas de bibliothèque).
  Scripts jetables écrits pour ça : un `cdp-eval.mjs <fichier.js>` (évalue du JS dans la page et affiche le JSON), `cdp-watch.mjs` (exceptions JS, erreurs HTTP, requêtes). Ils sont dans le dossier temporaire de la session, à recréer au besoin (une vingtaine de lignes).
- **Capture d'écran** de la montre : sous PowerShell, passer par `cmd /c "adb -s 0123456789 exec-out screencap -p > fichier.png"`
  (la redirection PowerShell **corrompt** le PNG).
- **PowerShell 5.1** : `ConvertTo-Json` d'une chaîne lue avec `Get-Content` renvoie un **objet** ; pour fabriquer du JS à injecter, utiliser Node. Un commentaire XML contenant `--` casse le manifeste.
- Pour tester un style sans rebuild : l'injecter en direct via CDP avec `new CSSStyleSheet()` + `document.adoptedStyleSheets`, capturer l'écran, puis copier dans `override.css`.
- La montre « se déconnecte » parfois d'adb (surtout la 2e) : débrancher/rebrancher, `adb kill-server`.
- Après changement d'un fichier `assets\`, relancer `gradlew assembleDebug`, réinstaller (`install -r`), `am force-stop` puis `am start`.

---

## 6. Préférences et règles de l'utilisateur

- Répondre en **français** ; **expliquer le pourquoi** (il veut apprendre) ; ordonner par risque.
- **Ne jamais toucher** la montre `oxtak` ; **ne pas flasher** de ROM de soi-même ; ne pas modifier le pare-feu/réseau/réglages système de son PC (c'est lui qui le fait).
- **Ne pas contourner** de protections (PairIP, Cloudflare/captcha d'APKMirror) ; l'utilisateur télécharge lui-même les fichiers bloqués.
- Ne pas proposer : recopie d'écran, relais, serveur distant ; ne pas relancer le débat Google Play/GMS.
- Rien n'est commité. Ne pas commiter sans demande explicite.
- Ne jamais lire ni afficher de clés d'API (`GROQ_API_KEY` du `relay\.env`, etc.).

---

## 7. Prochaines étapes suggérées

1. **Réduire la lenteur** (le mode vocal marche, il est juste lent) : commencer par MESURER (profil des scripts les plus coûteux, mémoire, charge, température), puis appliquer les idées par ordre de risque, avec mesures avant/après (temps jusqu'à la zone de saisie prête).
2. **Fiabiliser sous lenteur** : les envois ou réponses qui n'arrivent jamais doivent être détectés (indicateur d'attente, relance, plus de patience), au lieu de rester muets.
3. Simplifier encore l'interface (panneaux latéraux, écrans de conversation) une fois les performances compréhensibles ; sélecteurs par `aria-label`/`data-testid`.
4. **Porter la watchface sur la Joystar (Android 13)** et vérifier les restrictions de lancement en arrière-plan, puis l'enchaîner avec `com.watchai.webtest` comme cible.
5. Mode kiosque / launcher par défaut, tests de redémarrage, vérification des conditions d'utilisation.

---

## 8. Idées d'accélération (proposées le 2026-12-07, NON mesurées ni appliquées)

Diagnostic de départ : le coût est l'**exécution JavaScript sur le fil principal** (CPU 4 × 1,5 GHz, 1,9 Go de RAM, Chromium 109). Quand ce fil est bloqué, les gestionnaires de réseau
de la page n'avancent plus, d'où des envois/réponses qui « n'arrivent jamais ». **Correction après mesures (§9)** : un rechargement « à chaud » prend ~49 s, comme un démarrage à froid (~47 s) : le document est chargé en ~4-8 s, mais l'interface met ~45 s de plus à s'exécuter. Le cache ne sert donc à rien ; le gain vient de **ne jamais recharger la page** ou de réduire le JavaScript exécuté.

| # | Idée | Gain attendu | Risque | Effort |
|---|---|---|---|---|
| 0 | **Mesurer d'abord** (lecture seule) : `dumpsys meminfo`, `top`, fréquence CPU réelle et gouverneur (`/sys/devices/system/cpu/cpu*/cpufreq/`), limitation thermique, mode économie d'énergie, trace CDP (`Tracing`/`Profiler`) pour classer les scripts par temps CPU | oriente tout le reste | nul | faible |
| 1 | **Verrou Wi-Fi haute performance + écran allumé** pendant l'usage (`WifiManager.WifiLock`, `FLAG_KEEP_SCREEN_ON`) : les montres coupent agressivement Wi-Fi/CPU, ce qui peut faire tomber des requêtes | moyen, surtout sur la fiabilité | faible | faible |
| 2 | **Garder la PAGE vivante** (pas seulement le moteur : un rechargement coûte ~49 s même avec le cache) : une seule WebView conservée en mémoire, jamais détruite ni rechargée entre deux réveils, chargée une fois au démarrage de la montre pendant que la watchface est affichée | **élevé** sur l'attente perçue | faible-moyen (mémoire) | moyen |
| 3 | **Écran d'attente + garde-fous** : indicateur de chargement natif, détection d'un envoi sans réponse, rechargement automatique si la page se fige | élevé sur l'impression, et ça rattrape les « jamais arrivé » | faible | moyen |
| 4 | **WebView plus récente** : le moteur 109 est ancien ; un Chromium récent a un V8 nettement plus rapide et supprime le besoin de la plupart des polyfills. À vérifier en lecture seule : `adb shell dumpsys webviewupdate` (fournisseurs acceptés par la ROM). Ne marche que si la ROM autorise le paquet ; en production il faudrait l'intégrer à la ROM (Joystar) ou à notre installeur | **potentiellement élevé** | moyen (compatibilité ROM, licence de redistribution) | moyen |
| 5 | **Profiler puis neutraliser des chunks JS inutiles** (`shouldInterceptRequest` renvoie un fichier vide pour des fonctions jamais utilisées sur montre : génération d'images, projets, tâches…). Les chunks chargés à la demande échouent alors seulement quand on ouvre ces fonctions | moyen-élevé | **moyen-élevé** (le site peut planter ; à retester à chaque mise en ligne de grok.com) | élevé |
| 6 | **Alléger le rendu CSS** : retirer ombres/filtres/dégradés/masques (`box-shadow`, `filter`, `mask`), `content-visibility:auto` sur les longues conversations, limiter l'historique du panneau latéral | faible-moyen | faible | faible |
| 7 | **Nettoyer la ROM** : désactiver/retirer les services du fabricant inutiles (RAM et CPU libérés). Réversible avec `pm disable-user`, mais c'est un changement d'état du système, à décider par l'utilisateur ; en production, à demander à Joystar dans la ROM | moyen | moyen | moyen |
| 8 | **Priorité du moteur de rendu** : `WebView.setRendererPriorityPolicy(RENDERER_PRIORITY_IMPORTANT, false)`, et accélération matérielle bien active | faible | faible | faible |

Ordre conseillé : 0 → 1 → 2 → 3 (peu risqué, gain fiable), puis vérifier 4 (le plus gros levier probable), puis 5 uniquement si les mesures montrent un ou deux scripts dominants.
Dernier recours si le plancher reste trop haut après ces étapes : une interface native sur l'API xAI (idée 2, écartée « pour l'instant » par l'utilisateur) ; ne pas la proposer avant d'avoir épuisé ce qui précède.

---

## 9. Mesures réelles sur la Joystar (2026-12-07, batterie 11-17 % en charge USB)

Méthode : lecture seule via adb (`top`, `/proc`, `dumpsys`) + DevTools (profileur, `Performance.getMetrics`, événements réseau, `Network.setBlockedURLs`). Scripts jetables, à recréer au besoin.

| Mesure | Résultat |
|---|---|
| Temps jusqu'à la zone de saisie prête | **~47 s** (démarrage à froid), **49,5 / 48,8 s** (rechargements à chaud) : stable, donc **le cache n'aide pas** |
| Document chargé / événement `load` | ~3,8 s / ~7,6 s : la page « arrive » vite, c'est l'exécution qui est longue |
| Temps de tâches du moteur | ~47-55 s dont **JavaScript ≈ 37-38 s (≈ 77 %)** ; mise en page 0,6 s ; calcul des styles 2 s |
| Réseau | 413 requêtes mais ~**251 Ko** transférés (tout vient du cache) ; 203 scripts, **1,6 Mo de JS décompressé** à analyser/compiler/exécuter à chaque chargement |
| Répartition CPU (profil) | `(program)` 10,3 s ; un seul chunk `cdn.grok.com/_next/static/chunks/3i7r74q7aksgw.js` (269 Ko) **9,1 s** ; ramasse-miettes **4,5 s** (tas JS de 28-36 Mo seulement) ; 195e3xxpv6bot.js 4,2 s ; runtime Turbopack 4,0 s ; 0bt4-sc7u411k.js 3,7 s. Les 4 premiers scripts ≈ 40 % |
| Scripts tiers | ~15 domaines (cookielaw/OneTrust, googletagmanager, doubleclick, stripe, linkedin, facebook, tiktok, snapchat, reddit, twitter, cloudflareinsights…). Les **bloquer ne fait gagner que ~2,5 s** (47 s au lieu de 49,5 s) : **ce n'est pas la cause** |
| CPU | 4 cœurs, **1,5 GHz = maximum matériel**, atteint pendant le chargement (gouverneur `schedutil`, fréquences 0,41 à 1,5 GHz) ; utilisation 300-400 % par moments, partie système 30-85 % |
| Mémoire | 1,93 Go total, **1,87 Go utilisés** ; `ro.config.low_ram=true` (mode Android Go) ; ~**1 Go écrit dans le swap compressé** depuis le démarrage (`pswpout` 259 100 pages), ~690 Mo relus (`pswpin` 176 526), 185 000 défauts de page majeurs. Renderer WebView ≈ 436 Mo |
| Processus du fabricant | ~10 processus de 80-130 Mo chacun inutiles pour notre usage (`com.android.phone`, `smspush`, `callrecorder`, `asr.offlinelog`, `asr.ims`, `asrmicro.camera`, `android.se`, messaging…), ≈ 0,8 Go cumulés |
| Thermique | batterie 36 °C au repos, **46 °C** pendant un chargement en charge USB : un bridage thermique est possible (non mesurable sans root) |
| GPU | PowerVR BXE-2-32, OpenGL ES 3.2, accélération matérielle active : **le rendu n'est pas le problème** |
| ROM | `ro.build.type=userdebug`, `ro.debuggable=1` (donc `adb root` et réglages WebView par fichier de flags possibles pour des essais) |
| WebView | `dumpsys webviewupdate` : seul `com.android.webview` 109.0.5414.123 est valide ; `com.android.chrome` est listé mais non installé. Un moteur plus récent suppose un paquet `com.android.webview` plus récent intégré à la ROM (Joystar) ou, en essai sur cette ROM userdebug, remplacé via `adb root`/`remount` |

### Conclusions
1. La lenteur est **calculatoire** : ~1,6 Mo de JS à exécuter sur un CPU à 1,5 GHz, à chaque chargement de page. Pas le réseau, pas les trackers, pas le rendu.
2. Optimiser les assets, le cache ou bloquer les tiers n'apporte presque rien. Les leviers réels : (a) **ne jamais recharger** la page, (b) **réduire le JS** (neutraliser des chunks, risqué), (c) **un moteur plus rapide** (WebView plus récente), (d) **libérer de la RAM** (nettoyage ROM) pour limiter swap et ramasse-miettes.
3. Pistes d'essai peu coûteuses grâce à `userdebug` : fichier de flags WebView (`/data/local/tmp/webview-command-line`, option `--js-flags` pour agrandir le tas JS et réduire le ramasse-miettes ; tester l'effet du mode « low-end » activé par `low_ram`), à valider par mesure.

---

## 10. « Page vivante » : implémentée et testée (2026-12-07)

**But** : ne payer qu'UNE FOIS les ~49 s de chargement de grok.com (voir §9), en gardant la page chargée tant que le processus vit.

**Réalisation (projet `webview-test`)**
- `PageHolder.kt` (singleton) : possède la WebView, créée avec un `MutableContextWrapper` dont la base est l'activité tant qu'elle est affichée, puis le contexte de l'application (évite de fuir une activité détruite). `acquire(activity)` rattache la page existante ou en crée une (`fresh`) ; `release()` la détache sans la détruire ; `discard()` la détruit si son processus de rendu est mort. Un client « détaché » traite `onRenderProcessGone` quand aucune activité n'est affichée (sinon Android arrête toute l'appli).
- `KeepAliveService.kt` : service **au premier plan** (notification minimale, `START_STICKY`) qui empêche Android de tuer le processus quand l'activité n'est plus visible (la montre est en `low_ram`). Permission `FOREGROUND_SERVICE` ajoutée au manifeste.
- `MainActivity.kt` : n'appelle plus `web.destroy()` ; seule la première activité charge `https://grok.com` ; les suivantes remettent seulement leurs clients (`WebViewClient`/`WebChromeClient`, liés à l'activité). `onDestroy` ne détache la page que si elle est encore dans SA vue (Android peut créer la nouvelle activité AVANT de détruire l'ancienne : bogue rencontré et corrigé, « The specified child already has a parent »). `configChanges` étendu (locale, uiMode, fontScale, layoutDirection). `setRendererPriorityPolicy(IMPORTANT, false)`.

**Tests sur la Joystar** (marqueur JavaScript posé dans la page, comparé avant/après ; même numéro de processus) :
| Épreuve | Résultat |
|---|---|
| Relance avec `--activity-clear-task` (ancienne activité détruite après la nouvelle) | page identique, prête, même processus |
| Touche accueil 15 s puis retour | page identique, `oom_score_adj` 50 (protégé) |
| Écran éteint 8 s puis rallumé | page identique |
| Tâche retirée (`am stack remove`, comme un balayage des récents) : activité détruite, page détachée, puis relance | page identique, journal « page conservée rattachée : pas de rechargement » |
| Plantage du processus de rendu (`Page.crash`) | l'appli ne plante pas, la page abîmée est détruite, une neuve est chargée |
| `am kill-all` (nettoyage système des processus en cache) | processus et page survivent |

**Limites / à savoir**
- Le **premier** chargement coûte toujours ~50 s (inchangé) ; la page vivante supprime les suivants. Après un redémarrage de la montre ou une mort du processus, il faut reparcourir ce chargement.
- Mémoire : le processus de l'appli ≈ 209 Mo RSS (PSS 113 Mo) + le renderer WebView (≈ 436 Mo mesuré) : coût réel sur 1,9 Go.
- **Piège découvert** : une page chargée pendant que l'écran est **éteint** se bloque à moitié (DOM « Skip to main content », CPU au repos, jamais prête). Tout **préchargement au démarrage** doit donc attendre un écran allumé (ou garder l'activité visible) ; à valider avant de le coder.
- Le cas « renderer mort pendant qu'aucune activité n'est affichée » n'a pas pu être déclenché directement (le plantage n'a été signalé qu'au rattachement) : le client « détaché » est une protection non exercée en isolation.
- Rien de ce qui précède n'est commité (le dépôt GitHub contient la version d'avant).
