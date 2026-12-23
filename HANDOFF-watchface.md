# WatchFace Oxtak

Le projet Android `watchface` dessine le cadran de la Joystar AI S11 (Android 13, API 33). Le paquet est `com.watchai.watchface`. Le rendu Canvas utilise un repère de 368 × 448 et affiche l’heure sur 12 h, le jour, la date, la batterie et le Wi-Fi.

L’appli est le seul écran d’accueil de la montre : l’utilisateur ne voit que le cadran et Oxtak.

## Utilisation

- **Premier démarrage** : un onboarding demande la langue (change la langue de toute la montre), le Wi-Fi puis le fuseau horaire (tous deux passables). Il se désactive ensuite tout seul.
- **Glissement vers la gauche** : ouvre Oxtak (`com.oxtak.grokaudit`).
- **Glissement vers la droite** : propose « Reset the onboarding? ». Sert aussi à changer de Wi-Fi sans PC.
- **Glissement vers le haut** : rien, volontairement.
- **Glissement depuis le bord haut** : réglages rapides d’Android, comme d’habitude.
- **Appui long** : carrousel de palettes. Glisse horizontalement pour les parcourir, puis touche le cadran pour mémoriser ton choix.
- **2e bouton physique** (pas celui de marche/arrêt), via `BackButtonService.kt` (il envoie la touche F1, que ce service transforme) : dans Oxtak, retour au cadran, comme le glissement depuis le bas ; ailleurs, « retour » (réglages, onboarding, fenêtres d'Android). Sur le cadran il ne fait rien ; dans le carrousel, il le referme sans changer de couleur.
- Depuis le cadran verrouillé, Android demande le déverrouillage si nécessaire avant d’ouvrir quoi que ce soit.

**Verrouillage** (`Kiosk.kt`), appliqué par l’appli à chaque démarrage, sans PC : écran des applis récentes désactivé, aucun geste ne mène au bureau Android d’origine.

## Clé de signature

Toutes les applis du dépôt (watchface, Oxtak, `grok-native`, `oxtak-keyboard`) sont signées avec la **même clé d’équipe** : Oxtak réserve la permission `WARM_GROK` aux applis de la même clé, et une mise à jour doit garder la clé de l’appli installée. La clé se range dans `WatchAI\cles\debug.keystore`, **jamais dans git** (le `.gitignore` l’exclut). Chaque `build.gradle.kts` l’utilise si elle est présente, sinon la clé de test habituelle du PC.

Compiler Oxtak (sans `local.properties`, on indique le SDK par variable d’environnement), puis l’installer comme une appli ordinaire :

```powershell
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
.\watchface\gradlew.bat -p grok-native/official-bridge-poc assembleDebug
& $watchAdb -s 0123456789 install -r .\grok-native\official-bridge-poc\build\outputs\apk\debug\OxtakGrokProbe-debug.apk
```

## Compilation et installation

L’onboarding et le verrouillage ont besoin de droits réservés aux applications système : la watchface s’installe dans `/system/priv-app` (ROM userdebug requise), pas avec `adb install`.

```powershell
.\watchface\gradlew.bat -p watchface assembleDebug
powershell -ExecutionPolicy Bypass -File .\watchface\system\installer.ps1
$watchAdb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
```

`installer.ps1` retire une éventuelle copie ordinaire de l’appli, copie l’APK et ses deux fichiers de droits (`watchface/system/`), puis redémarre la montre. Si la montre ne répond plus après le redémarrage (câble USB), la rebrancher et relancer le script.

Ce que l’appli règle elle-même, sans PC :

- **Appli d’accueil par défaut** (rôle HOME d’Android) : demandée à la fin de l’onboarding, Android affiche sa propre fenêtre de confirmation. Sans ce réglage, le glissement rapide depuis le bas mène au bureau Android d’origine. Pour la redemander : glissement vers la droite, « Reset ». Attention : après un refus, Android ajoute « Don't ask again » ; une fois cochée (ou après deux refus), il refuse toute nouvelle demande sans rien afficher. Seul recours : `adb shell cmd role add-role-holder android.app.role.HOME com.watchai.watchface`.
- **Services d’accessibilité** d’Oxtak et du bouton retour (`AccessibilitySetup.kt`) : rallumés à chaque affichage du cadran s’ils sont éteints, par exemple après une réinstallation d’Oxtak.

Toute permission privilégiée ajoutée au manifeste doit aussi être ajoutée à `privapp-permissions-com.watchai.watchface.xml`, sinon la montre peut ne plus démarrer.

La Joystar cible a exactement le numéro de série `0123456789`. La montre `0123456789ABCDEF` appartient à un autre projet.

Pour ouvrir un aperçu avec une heure et une batterie simulées, lance la commande suivante.

```powershell
& $watchAdb -s 0123456789 shell am start -n com.watchai.watchface/.PreviewActivity --es time 2026-11-15T22:29 --ei battery 70 --ez charging true --ei wifi 2
```

## Fichiers principaux

| Fichier | Rôle |
| --- | --- |
| `WatchfaceActivity.kt`, `WatchfaceHomeActivity.kt` | Cadran, gestes (Oxtak, onboarding) et carrousel |
| `onboarding/OnboardingActivity.kt`, `onboarding/DeviceSettings.kt` | Onboarding et réglages système (langue, fuseau) |
| `Kiosk.kt` | Verrouillage de la montre |
| `AccessibilitySetup.kt`, `BackButtonService.kt` | Services d’accessibilité : Oxtak, et le 2e bouton devenu « retour » |
| `FaceSettings.kt`, `FacePalette.kt` | Palette et réglages persistants |
| `WatchfaceRenderer.kt`, `WatchfaceState.kt` | Rendu et données du cadran |
| `PreviewActivity.kt` | Aperçu et réglages (développement, ouvert par adb) |
| `WakeService.kt`, `BootReceiver.kt` | Réaffichage du cadran et relance après un redémarrage |
| `WatchfaceWallpaperService.kt` | Fond animé Android |
| `system/` | Installation en appli système et liste blanche des permissions |
