# WatchFace Oxtak

Le projet Android `watchface` dessine le cadran de la Joystar AI S11 (Android 13, API 33). Le paquet est `com.watchai.watchface`. Le rendu Canvas utilise un repère de 368 × 448 et affiche l’heure sur 12 h, le jour, la date, la batterie et le Wi-Fi.

## Utilisation

- Dans l’aperçu WatchFace, touche **Choisir l’écran d’accueil** et sélectionne WatchFace pour en faire le lanceur Android.
- Un glissement vers le haut ouvre le tiroir d’applications Android. Depuis le cadran verrouillé, Android demande le déverrouillage si nécessaire.
- Un appui long ouvre le carrousel de palettes. Glisse horizontalement pour les parcourir, puis touche le cadran pour mémoriser ton choix.
- Le bouton **Mode watchface** active le service qui réaffiche le cadran après extinction et se relance au démarrage. Le choix du lanceur Android se règle séparément.
- Le bouton **Aperçu comme fond d’écran** ouvre l’aperçu Android du fond animé.

## Compilation et installation

Depuis la racine du dépôt, utilise le JDK configuré dans Android Studio et le SDK Android installé.

```powershell
.\watchface\gradlew.bat -p watchface assembleDebug
$watchAdb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
& $watchAdb -s 0123456789 install -r .\watchface\app\build\outputs\apk\debug\app-debug.apk
```

La Joystar cible a exactement le numéro de série `0123456789`. La montre `0123456789ABCDEF` appartient à un autre projet.

Pour ouvrir un aperçu avec une heure et une batterie simulées, lance la commande suivante.

```powershell
& $watchAdb -s 0123456789 shell am start -n com.watchai.watchface/.PreviewActivity --es time 2026-11-15T22:29 --ei battery 70 --ez charging true --ei wifi 2
```

## Fichiers principaux

| Fichier | Rôle |
| --- | --- |
| `WatchfaceActivity.kt`, `WatchfaceHomeActivity.kt` | Cadran, geste de retour au lanceur Android et carrousel |
| `FaceSettings.kt`, `FacePalette.kt` | Palette et réglages persistants |
| `WatchfaceRenderer.kt`, `WatchfaceState.kt` | Rendu et données du cadran |
| `PreviewActivity.kt` | Aperçu et réglages |
| `WakeService.kt`, `BootReceiver.kt` | Réaffichage du cadran et relance après un redémarrage |
| `WatchfaceWallpaperService.kt` | Fond animé Android |
