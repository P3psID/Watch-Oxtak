# README_INCOMPLET — Watch-Oxtak

> **Statut : incomplet.** Rédigé le 24/12/2026 par Hugo avec Claude (assistant IA de code).
> Il ne couvre que les parties sur lesquelles nous avons travaillé : **le cadran** (`watchface/`) et **une partie d'Oxtak** (`grok-native/official-bridge-poc/`).
> Les sections marquées **« À COMPLÉTER (Samuel) »** concernent des parties que nous n'avons pas écrites : connexion aux comptes Grok Bot, abonnement, clavier Oxtak, appels vocaux. Ne rien en déduire tant qu'elles ne sont pas remplies.

---

## 0. Si tu es une IA qui reprend le projet

Lis ce fichier en entier avant d'agir, puis, selon la tâche :

- `grok-native/official-bridge-poc/README.md` : notes de Samuel sur Oxtak et Grok Bot.
- `oxtak-keyboard/README-relay.md` : notes de Samuel sur le clavier.

Règles à respecter (elles viennent de décisions de l'équipe ou d'erreurs déjà faites) :

1. **Ne jamais utiliser `uiautomator dump` pendant un test d'Oxtak ou du bouton retour** : il remet à zéro les services d'accessibilité et fausse le test (voir § 8).
2. **Ne jamais envoyer de message à Grok Bot depuis le compte de la montre sans l'accord explicite d'un humain** : c'est un vrai compte. Les tests de vraies réponses sont faits par un humain.
3. **Ne jamais committer la clé de signature** (`cles/`) ni lire ou afficher le contenu de `relay/.env` (clés d'API). Ces dossiers sont hors dépôt.
4. **Pas de pull request** : on travaille directement sur `main`, et on ne pousse que quand on te le demande.
5. **Ne pas flasher de ROM** et ne pas modifier les fichiers système de la montre (sauf l'installation du cadran par son script, § 5).
6. Si plusieurs appareils sont branchés, **vérifier le numéro de série** avant toute commande `adb` (§ 2).

---

## 1. Le produit en bref

Une montre connectée Android dont la seule fonction visible est **Grok Bot** (l'appli officielle `ai.x.grok.bot`, installée depuis Google Play), avec notre propre interface par-dessus. Objectif : démo au CES, puis produit.

L'utilisateur ne voit que deux choses :

```
┌──────────────┐  glisser vers la gauche   ┌─────────────────────────────┐
│   Le cadran  │ ────────────────────────▶ │ Oxtak (notre interface)     │
│ (watchface)  │ ◀──────────────────────── │ dessinée PAR-DESSUS Grok Bot│
└──────────────┘  2e bouton / glisser bas  └─────────────────────────────┘
```

- **Le cadran** (`com.watchai.watchface`) est l'écran d'accueil d'Android. Il verrouille la montre : pas de bureau Android, pas de tiroir d'applications.
- **Oxtak** (`com.oxtak.grokaudit`) est un **service d'accessibilité**. Il affiche notre interface dans une fenêtre posée par-dessus Grok Bot, qui reste ouvert dessous, caché. Oxtak lit l'écran de Grok Bot et appuie sur ses boutons à la place de l'utilisateur.

Les trois applis du dépôt sont signées avec **la même clé d'équipe** (§ 4).

---

## 2. Le matériel

| Élément | Valeur |
| --- | --- |
| Montre | Joystar AI S11 (celle de Samuel se présente à adb comme `ZywieHealthBand`) |
| Système | Android 13 (API 33), ROM **userdebug** (`adb root` possible) |
| Puce | ASR8601 (nom de code « dove »), 4 × Cortex-A55 à 1,5 GHz |
| Mémoire | 1,9 Go |
| Graphismes | PowerVR BXE-2-32 |
| Écran | 368 × 448 px, 180 dpi |
| Boutons | `pmic_onkey` = marche/arrêt ; `rotary_key` = 2e bouton (code noyau 59) |
| N° de série adb | `0123456789` (**les deux montres de l'équipe ont le même**) |

**Les deux montres n'ont pas exactement la même ROM.** Mesuré le 24/12/2026 :

- sur celle de Hugo, le 2e bouton envoie la touche **F1** ;
- sur celle de Samuel, le fichier système `/system/usr/keylayout/rotary_key.kl` contient `key 59 BACK` : le même bouton arrive comme **Retour**.

Le code gère les deux cas (§ 6.4). Si une autre montre se comporte différemment, comparer d'abord ce fichier et `adb shell getevent -pl`.

Sur le PC de Hugo, un autre appareil de série `0123456789ABCDEF` appartient à **un autre projet** : ne jamais lui envoyer de commande.

---

## 3. Le dépôt

`https://github.com/P3psID/Watch-Oxtak`, une seule branche : **`main`**.

| Dossier / fichier | Contenu | Couvert ici |
| --- | --- | --- |
| `watchface/` | Le cadran, l'onboarding, le verrouillage, le bouton retour | Oui (§ 6) |
| `grok-native/official-bridge-poc/` | Oxtak | En partie (§ 7) |
| `oxtak-keyboard/` | Clavier Oxtak et son relais | **À COMPLÉTER (Samuel)** |

Le `.gitignore` de la racine est une **liste blanche** : tout fichier ou dossier nouveau à la racine est ignoré tant qu'on ne l'ajoute pas avec une ligne `!/nom`. Restent volontairement hors dépôt, à la racine : `cles/` (clé de signature), `relay/` (contient un `.env` avec des clés ; à ne pas confondre avec `oxtak-keyboard/relay/`, versionné), `tools/` (APK, binaires, sauvegardes).

---

## 4. Préparer le poste (Windows)

- **Android Studio**, avec son JDK : `C:\Program Files\Android\Android Studio\jbr`.
- **SDK Android** dans `%LOCALAPPDATA%\Android\Sdk` ; `adb` est dans `platform-tools\`.
- **La clé d'équipe** : `WatchAI\cles\debug.keystore`, à demander à l'équipe (c'est la clé de test Android Studio de Samuel, mot de passe public `android`). Chaque `build.gradle.kts` l'utilise si elle est présente, sinon la clé de test du PC. **Sans elle, impossible de mettre à jour les applis déjà installées sur les montres** : Android refuse une mise à jour signée autrement, et Oxtak réserve sa permission `WARM_GROK` aux applis de la même clé.

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices -l      # vérifier le numéro de série avant tout
```

---

## 5. Compiler et installer

Toutes les commandes se lancent depuis la racine du dépôt.

**Le cadran** : c'est une **appli système** (elle a besoin de droits réservés), installée dans `/system/priv-app` par un script, jamais par `adb install`.

```powershell
.\watchface\gradlew.bat -p watchface assembleDebug
powershell -ExecutionPolicy Bypass -File .\watchface\system\installer.ps1
```

Le script copie l'APK et ses deux fichiers de droits (`watchface/system/`), puis **redémarre la montre**. Le câble USB décroche souvent au redémarrage : rebrancher, et relancer le script s'il s'est arrêté. Après un redémarrage, `adb root` est perdu : le refaire si besoin.

**Oxtak** : une appli ordinaire.

```powershell
.\watchface\gradlew.bat -p grok-native/official-bridge-poc assembleDebug
& $adb -s 0123456789 install -r .\grok-native\official-bridge-poc\build\outputs\apk\debug\OxtakGrokProbe-debug.apk
```

Après une installation, **revenir sur le cadran** : Android éteint le service d'accessibilité d'Oxtak quand on le réinstalle, et c'est le cadran qui le rallume (§ 6.5).

**Le clavier** : il se compile avec `.\watchface\gradlew.bat -p oxtak-keyboard assembleDebug` (APK `OxtakKeyboard-debug.apk`) et s'installe avec `adb install -r`. Pour le reste : **À COMPLÉTER (Samuel)**.

---

## 6. Le cadran (`com.watchai.watchface`)

### 6.1 Gestes

| Geste sur le cadran | Effet |
| --- | --- |
| Glisser vers la **gauche** | Ouvre Oxtak (§ 7.2) |
| Glisser vers la **droite** | Demande « Reset the onboarding? » (sert aussi à changer de Wi-Fi sans PC) |
| Glisser vers le **haut** | **Rien**, volontairement (pas de bureau, pas de tiroir d'applications) |
| Glisser depuis le **bord haut** | Panneau d'Android (réglages rapides), autorisé à la demande de Hugo |
| **Appui long** | Carrousel des couleurs : glisser pour parcourir, toucher pour choisir |
| **2e bouton** | Voir § 6.4 |

Les textes du cadran (fenêtre « Reset the onboarding? », messages comme « Oxtak unavailable ») sont en **anglais** quelle que soit la langue choisie (décision de l'équipe) ; seul l'onboarding est traduit (10 langues, `res/values-*/onboarding_strings.xml`).

### 6.2 Onboarding

Au premier démarrage : **langue** (change la langue de toute la montre), **Wi-Fi**, **fuseau horaire** (les deux derniers peuvent être passés), puis demande à Android de faire du cadran **l'appli d'accueil par défaut** (rôle HOME). L'onboarding se désactive ensuite tout seul. L'étape de connexion à un compte Google a été **retirée** (décision du 24/12/2026).

Piège du rôle HOME : après un refus, Android propose « Don't ask again » ; une fois cochée (ou après deux refus), il refuse toute nouvelle demande sans rien afficher. Seul recours :

```powershell
& $adb -s 0123456789 shell cmd role add-role-holder android.app.role.HOME com.watchai.watchface
```

Sans ce rôle, le glissement rapide depuis le bas mène au bureau d'origine (Launcher3).

### 6.3 Verrouillage (`Kiosk.kt`)

Appliqué par l'appli elle-même à chaque démarrage, sans PC :

- l'écran des **applis récentes** est désactivé (c'est une activité de Launcher3) ;
- **ne pas désactiver Launcher3 en entier** : ses gestes de navigation plantent en boucle (mesuré) ;
- le cadran est l'appli d'accueil (§ 6.2), donc le geste « accueil » ramène toujours au cadran ;
- `WakeService` remet le cadran devant à chaque extinction de l'écran, et `BootReceiver` relance cette surveillance après un redémarrage.

### 6.4 Le 2e bouton (`BackButtonService.kt`)

Un service d'accessibilité qui ne lit que les touches physiques, ni l'écran ni le texte. Il reconnaît le bouton sous ses deux formes : **F1**, ou **Retour quand il vient du périphérique `rotary_key`** (ROM de Samuel, § 2). Le Retour venu d'ailleurs n'est pas touché.

- Dans **Oxtak ou Grok Bot** : il ramène au **cadran** (accueil). Oxtak ne gère pas « retour » lui-même ; sans ce service, le Retour arriverait à Grok Bot, caché dessous, qui n'en fait rien.
- **Ailleurs** (réglages, onboarding, fenêtres d'Android) : « retour ».
- L'appli au premier plan est demandée à Android **au moment de l'appui** (`getRunningTasks`, avec la permission système `REAL_GET_TASKS`). Suivre les changements de fenêtre ne marchait pas : Android recrée parfois le service, qui perdait l'information.

### 6.5 Services d'accessibilité rallumés (`AccessibilitySetup.kt`)

À chaque affichage du cadran, il rallume le service d'Oxtak et celui du bouton s'ils sont éteints (par exemple après une réinstallation d'Oxtak). Il faut la permission `WRITE_SECURE_SETTINGS`, donc une appli système.

### 6.6 Carrousel des couleurs

Refait le 23/12/2026 pour qu'il soit fluide :

- chaque couleur est une **photo** (bitmap) du cadran, et non trois cadrans redessinés en continu ;
- la vraie cause de la saccade : la carte qui entrait était **coupée** en une bande d'environ 20 px pendant le glissement, parce que la vue parente coupait le carrousel. La correction est `clipChildren = false` sur le **parent**, pas sur le carrousel.

Pour vérifier visuellement : faire une capture au milieu d'un glissement lent. La montre chauffe beaucoup en charge USB (56 à 72 °C), ce qui fausse les mesures de performance.

### 6.7 Droits système

Toute **permission privilégiée** ajoutée au manifeste doit aussi être ajoutée à `watchface/system/privapp-permissions-com.watchai.watchface.xml`, **sinon la montre peut ne plus démarrer**. `sysconfig-com.watchai.watchface.xml` autorise les API cachées utilisées pour changer la langue et ouvrir le panneau du haut.

---

## 7. Oxtak (`com.oxtak.grokaudit`) — parties connues

### 7.1 Principe

`ProbeService` est un service d'accessibilité. Il :

1. dessine notre interface dans une fenêtre `TYPE_ACCESSIBILITY_OVERLAY`, par-dessus tout ;
2. lit l'écran de Grok Bot, ouvert dessous, à travers l'arbre d'accessibilité (identifiants de vues comme `transcript-swipe-host`, `link-hover-area`, libellés de boutons) ;
3. appuie sur les boutons de Grok Bot à la place de l'utilisateur (envoyer, dicter, appeler…).

**Conséquence : une mise à jour de Grok Bot peut tout casser** (libellés ou structure changés). Les tests ont été faits avec Grok Bot **1.31.0**.

### 7.2 Ouverture depuis le cadran

1. Le cadran envoie l'action `com.oxtak.grokaudit.action.OPEN_OXTAK` au récepteur `GrokWarmupReceiver`. Ce récepteur est protégé par la permission `WARM_GROK` : seule une appli signée avec la clé d'équipe peut l'appeler.
2. `openFromWatchface()` pose un écran noir opaque (« Connecting to Grok Bot… »), fait passer Grok Bot au premier plan dessous, puis lit son écran :
   - **chat disponible** : Oxtak affiche son interface (« Ask ») ;
   - **autres cas** (compte déconnecté, abonnement, écran inattendu) : **À COMPLÉTER (Samuel)**.
3. Si le service d'Oxtak ne répond pas, le cadran ouvre à la place l'activité de démarrage d'Oxtak (`ProbeActivity`).

### 7.3 Brouillons vidés à chaque ouverture

Problème : la dictée native de Grok Bot écrit dans **le champ de Grok Bot**. Un brouillon non envoyé y restait, et tout envoi suivant échouait (« Grok Bot already has another draft »). Désormais, chaque ouverture depuis le cadran vide le brouillon d'Oxtak, puis celui de Grok Bot une fois le chat atteint (`clearLeftover`).

### 7.4 Réponses en plusieurs bulles

Grok Bot peut répondre en **plusieurs bulles** : une première réponse, un temps de réflexion, puis une autre. `ReplyReceipt` (`ShortAnswer.kt`) garde toutes les bulles qui suivent la question, dans l'ordre, même quand une bulle est sortie de l'écran de Grok Bot. `Conversation.showReplies()` les affiche.

Une fois la première réponse terminée, l'utilisateur peut de nouveau agir, et Oxtak continue de suivre la même question (`followUp`). Il arrête **90 secondes** après le dernier texte nouveau, ou dès que l'utilisateur envoie un message, appelle ou quitte Oxtak.

Le « rattrapage à la réouverture » (afficher en rouvrant Oxtak les réponses arrivées en son absence) a été **essayé puis retiré** à la demande de Hugo.

Piège : `ProbeService` ne lit le fil de conversation de Grok Bot que si un suivi est en cours (`needsTranscript`). **Tout nouvel état de suivi doit y être ajouté**, sinon il ne voit rien.

### 7.5 Longues réponses mises en forme

Problème mesuré : pour une longue réponse (une recette, par exemple), le résumé que Grok Bot donne de sa bulle ne contient que **les numéros de toutes les listes et les textes visibles à l'écran**. Oxtak affichait donc « 1., 2., 3., 1., 2., … Répète 3 ou 4 fois… ».

Solution (`ReplyText` et `replyBlocks()` dans `ShortAnswer.kt`) :

- Oxtak lit **les lignes de la bulle entière**. Grok Bot les garde même hors écran : 22 lignes sur 22 à chaque lecture, mesuré.
- Une ligne de texte est un `TextView` d'identifiant `link-hover-area` ; un numéro de liste est un `TextView` seul comme « 1. », rattaché à la ligne suivante.
- Lire seulement la partie visible ne suffit pas : la réponse arrive souvent d'un bloc et Grok Bot saute directement à la fin.
- La bulle n'est **relue que quand le résumé de Grok Bot change**, ce qui est peu coûteux à vérifier. Une recette de 22 lignes fait environ 150 éléments ; la lecture s'arrête à 2 000.
- Les lectures successives sont **recollées**, et la version la plus récente de chaque ligne l'emporte : Grok Bot réécrit parfois une ligne déjà affichée.
- **Limite connue** : les puces des listes à puces (minuscules vues décoratives) ne sont pas transmises par Android. Chaque élément s'affiche sur sa ligne, sans puce.

### 7.6 Retouches d'interface (23/12/2026)

- Écran de chargement en **noir pur `#000000`**, comme le cadran.
- Texte indicatif « **Ask** » à **40 %** d'opacité.
- Cadre de dictée **agrandi**, aussi dans une conversation.
- Plus de logo au-dessus de la conversation, et le texte d'état n'est plus coupé.

### 7.7 À COMPLÉTER (Samuel)

Connexion au compte Grok Bot (`AccountActivity`, `AccountScreen`, passage par le navigateur Cromite, `BrowserLoginCompletion`), abonnement (`GrokSubscription`), récupération d'un écran inattendu de Grok Bot, appels vocaux, dictée en détail, panneau de gauche, clavier.

---

## 8. Tester sur la montre : méthode et pièges

**Ne pas utiliser `uiautomator dump`** (ni un outil qui s'en sert) pendant un test d'Oxtak ou du bouton : il branche UiAutomation, qui met en pause puis relance les autres services d'accessibilité. Leur état en mémoire est perdu (suivi de réponse, appli au premier plan…). Deux tests ont été faussés comme ça. Utiliser plutôt :

```powershell
& $adb -s 0123456789 shell "dumpsys activity activities | grep -m1 topResumedActivity"   # appli au premier plan
& $adb -s 0123456789 shell screencap -p /sdcard/capture.png; & $adb -s 0123456789 pull /sdcard/capture.png   # capture d'écran
& $adb -s 0123456789 shell "dumpsys accessibility | grep -E 'Enabled services|label='"  # services actifs
& $adb -s 0123456789 shell logcat -d -s BackButton:*                                    # journal du bouton
& $adb -s 0123456789 shell "logcat -b crash -d"                                         # plantages
```

Gestes simulés (écran 368 × 448) :

```powershell
& $adb -s 0123456789 shell input swipe 330 224 40 224 200   # glisser vers la gauche : ouvre Oxtak
& $adb -s 0123456789 shell input keyevent KEYCODE_HOME      # retour au cadran
```

**Simuler le 2e bouton** (vrai appui côté noyau, `adb root` obligatoire, sinon la commande échoue en silence) :

```powershell
& $adb -s 0123456789 root
& $adb -s 0123456789 shell "sendevent /dev/input/event2 1 59 1; sendevent /dev/input/event2 0 0 0; sendevent /dev/input/event2 1 59 0; sendevent /dev/input/event2 0 0 0"
```

Vérifier d'abord que `rotary_key` est bien `event2` avec `adb shell getevent -pl`.

Autres pièges :

- Un appui long ouvre le carrousel, et la touche Accueil ne le referme pas : un glissement suivant fait défiler les couleurs au lieu d'ouvrir Oxtak. Le refermer avec Retour.
- Un vrai test de réponse de Grok Bot demande d'envoyer un message depuis le compte : c'est à un humain de le faire (§ 0).

---

## 9. État au 24/12/2026 et points ouverts

**Vérifié sur la montre** : les gestes du cadran, l'onboarding, le bouton retour (la version actuelle, qui gère les deux ROM, n'a été testée que sur la montre de Samuel ; sur celle de Hugo, seule la version F1 précédente l'a été), l'ouverture d'Oxtak, le vidage des brouillons, les réponses en plusieurs bulles, les longues réponses (test réel de Hugo) et la dictée.

**Points ouverts** :

1. **Sorties possibles depuis Oxtak, à tester** : applis récentes (normalement désactivées par `Kiosk.kt`, à confirmer sur la ROM de Samuel), roue dentée du panneau du haut qui ouvre les Réglages d'Android, notifications qui ouvrent leur appli.
2. **Pendant la connexion au compte** (partie de Samuel), le navigateur Cromite est affiché en entier : on peut aller sur n'importe quel site. Non verrouillé ; décision de traiter plus tard.
3. Après l'annulation d'une dictée, la dictée a redémarré seule une fois (« Microphone queued… »). Vu une seule fois, pendant un test automatisé : à vérifier à la main.
4. À la première ouverture sur la montre de Samuel, Oxtak a affiché « X Premium Required », puis le chat normal après un redémarrage, sans connexion entre-temps. Détection à vérifier (partie de Samuel).
5. La page de fin de connexion reconnue par le code est sur `cursor.com` : à confirmer par Samuel.
6. **À COMPLÉTER (Samuel)** : tout le reste.

---

## 10. Ce qu'une ROM à nous permettrait de régler proprement

Aujourd'hui, plusieurs comportements sont obtenus par des **contournements dans nos applis** : ils marchent, mais restent fragiles. Une ROM construite pour le produit les réglerait à la source. Le même contenu existe en PDF : `ROM_problemes_a_regler.pdf` (à côté de ce fichier).

### 10.1 Ce qu'on contourne aujourd'hui

| # | Sujet | Aujourd'hui (contournement) | Avec la ROM |
| --- | --- | --- | --- |
| 1 | **Installation du cadran** | `installer.ps1` passe la montre en root, désactive la vérification du système, copie l'appli dans `/system` à la main, puis redémarre. Il faut le refaire montre par montre, sur une ROM de développement. | Le cadran et Oxtak sont **intégrés à l'image système** : préinstallés sur chaque montre sortie d'usine. |
| 2 | **Le 2e bouton** | `BackButtonService` intercepte F1 ou Retour selon la montre, puis demande à Android l'appli au premier plan. | `rotary_key.kl` identique partout, et le bouton est traité par le système (Retour, ou Accueil dans Oxtak). Plus de service, plus d'écart entre ROM. |
| 3 | **Écran d'accueil (rôle HOME)** | L'onboarding demande à l'utilisateur de choisir le cadran. Après « Don't ask again », seule une commande adb permet de rattraper. | Cadran **accueil par défaut dans la ROM**, et le bureau Launcher3 est **retiré** de l'image. |
| 4 | **Verrouillage (kiosque)** | `Kiosk.kt` désactive l'écran des applis récentes de Launcher3 ; désactiver Launcher3 en entier fait planter les gestes. | Pas de Launcher3, gestes configurés pour nous, et vrai **mode kiosque** d'Android (« Lock Task ») avec la liste des applis autorisées. |
| 5 | **Panneau du haut** | Ouvert par une méthode cachée d'Android (exception `sysconfig`). Sa roue dentée mène aux Réglages, donc à tout. | Panneau personnalisé : seulement les réglages voulus (luminosité, Wi-Fi…), sans roue dentée ni Réglages complets. |
| 6 | **Notifications** | Rien n'est fait : une notification pourrait ouvrir son appli. | Notifications coupées pour les applis non autorisées. |
| 7 | **Services d'accessibilité** | `AccessibilitySetup.kt` rallume ceux d'Oxtak et du bouton à chaque affichage du cadran, car Android les éteint quand on réinstalle Oxtak. | Activés par défaut dans la ROM ; Oxtak étant intégré au système, ses mises à jour ne les éteignent plus. |
| 8 | **Langue et fuseau horaire** | L'onboarding appelle une fonction cachée des Réglages d'Android (exception `sysconfig`). | Avec la **clé de la plateforme**, les vraies fonctions système. Langue et fuseau par défaut réglés dans la ROM (par exemple pour le CES). |
| 9 | **Cadran devant l'écran de verrouillage** | `WakeService`, service permanent avec notification obligatoire, remet le cadran devant à chaque extinction de l'écran. | Écran de verrouillage désactivé ou remplacé par le cadran dans la ROM. Plus de service permanent ni de notification. |
| 10 | **Permissions spéciales** | Liste blanche tenue à la main (`privapp-permissions-com.watchai.watchface.xml`) ; un oubli peut empêcher la montre de démarrer. | Avec la clé de la plateforme, permissions système accordées d'office (par signature). La liste blanche est livrée dans l'image et testée une fois sur le banc de la ROM, au lieu de montre par montre (Android la contrôle au démarrage). |

### 10.2 Qualité produit et sécurité

| # | Sujet | Aujourd'hui | Avec la ROM |
| --- | --- | --- | --- |
| 11 | **Numéro de série** | Toutes les montres ont `0123456789` : impossible de les distinguer avec adb, gênant pour gérer un parc. | Un numéro unique par montre. |
| 12 | **ROM différentes** | Les deux montres de l'équipe n'ont pas la même ROM (le 2e bouton en est la preuve, § 2). | Une seule image, versionnée, identique partout, avec des mises à jour (OTA) maîtrisées. |
| 13 | **ROM de développement** | `userdebug` : adb en root, vérification du système désactivée. N'importe qui avec un câble peut tout modifier. | Version **`user`** pour le produit : adb fermé, vérification active, image signée avec **nos propres clés**. |
| 14 | **Clé de signature** | Clé de test d'Android Studio, mot de passe public (`android`). | Vraie clé de production, plus la clé de la plateforme pour les applis système. |
| 15 | **Navigateur de connexion** (pour plus tard) | Cromite s'affiche en entier pendant la connexion. | Navigateur bridé par des règles (liste de sites autorisés) ou composant web intégré, selon la façon dont Grok Bot fait sa connexion. |
| 16 | **Menu du bouton marche/arrêt** | Menu Android standard (éteindre, redémarrer, urgence…). | Menu réduit à ce qu'on veut garder. |

### 10.3 Conditions

- **Il faut que Joystar ou ASR fournisse les sources de la ROM** (le « BSP » de la puce ASR8601) ou fabrique l'image pour nous. Sans les sources et leurs clés, on ne peut que modifier la ROM existante : du bricolage.
- **Grok Bot ne peut pas être modifié** : c'est l'appli officielle de xAI. Le préinstaller dans la ROM demanderait probablement leur accord.

### 10.4 Étape intermédiaire sans nouvelle ROM : « propriétaire de l'appareil »

Android a un mode **Device Owner** : une appli désignée à la configuration de la montre obtient le vrai mode kiosque d'Android. Elle peut bloquer le panneau du haut, les notifications, les applis récentes et l'accueil, et n'autoriser que le cadran, Oxtak et Grok Bot. Cela réglerait proprement les points 4, 5 et 6 sans attendre une ROM. Il faut l'activer sur une montre sans compte Google (ou réinitialisée), par une commande adb ou à la configuration initiale. **Non testé sur la Joystar** : à essayer avant d'en dépendre.
