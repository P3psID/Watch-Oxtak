# Oxtak et Grok Bot

Ce projet Android Kotlin utilise le paquet officiel `ai.x.grok.bot`. La Joystar AI S11 série ADB `0123456789` a servi aux essais sur Grok Bot 1.31.0 (3590), installé via Google Play.

## Grok Bot 1.34.0 (3848)

Oxtak 1.0.1 ouvre le menu latéral de Grok Bot 1.34.0 pour lire la fiche de compte, puis ferme la fiche et le menu pour revenir au chat. Si la lecture atteint son délai maximal, les commandes d’Oxtak redeviennent disponibles.

Sur la Joystar AI S11, l’APK 1.0.1 a été installé par-dessus Oxtak. L’ouverture depuis le cadran, l’affichage de l’adresse e-mail et de l’utilisation dans le panneau Compte, puis le retour à « Ask » ont été vérifiés avec Grok Bot 1.34.0 (3848). La dictée, les appels, la déconnexion et l’envoi avec réception d’une réponse restent à vérifier sur cette version. Les autres essais décrits ci-dessous datent de Grok Bot 1.31.0.

## Lancer Oxtak

1. Ouvrir **Oxtak** sur la montre.
2. Dans **Accessibility settings**, activer **Oxtak · Grok Bot** et valider le dialogue Android.
3. Revenir dans Oxtak et toucher **Open Oxtak** si la superposition ne s’ouvre pas automatiquement.

L’activité Oxtak sert à l’activation et ouvre l’activité officielle. Le service affiche les écrans personnalisés dans une fenêtre `TYPE_ACCESSIBILITY_OVERLAY`. Grok Bot reste l’activité Android sous la fenêtre. Le brouillon Oxtak affiche le texte dicté en lecture seule. Le service limite la lecture et les actions au paquet Grok Bot et retire le panneau lorsque la fenêtre cible est quittée.

## Interfaces Android observées

`ai.x.grok.bot/.MainActivity` reçoit le lien `grokbot://app/v1/prompt`. Android résout également le partage `ACTION_SEND` avec du texte vers Grok Bot. Il ne résout aucune activité `PROCESS_TEXT` pour ce paquet. Les services d’assistance et de reconnaissance de Grok Bot sont déclarés désactivés dans le manifeste. Le fournisseur exporté `GrokBotPresenceProvider` ne fait apparaître aucun contrat documenté pour les messages ou le contrôle d’appel. Oxtak utilise les contrôles accessibles au premier plan pour ces actions.

## Résultats des essais

| Fonction | État |
| --- | --- |
| Lien officiel `grokbot://app/v1/prompt` | Vérifié. Il préremplit le champ du Bot principal. L’envoi demande une action de l’utilisateur. |
| Envoi depuis Oxtak et réponse | Vérifiés sous la superposition. La question `31+8=?` a produit la bulle `39`. La lecture opère sur les lignes visibles de Grok Bot. |
| Dictée | Démarrage de la capture vérifié. L’arrêt natif remet la transcription dans le brouillon. La distinction entre validation et annulation dans Oxtak demande une validation sur plusieurs dictées. Android peut fournir une dictée locale si un moteur sur l’appareil et la permission micro sont disponibles. |
| Session vocale | Démarrage et fin d’appel vérifiés depuis Oxtak. Les états détaillés, la durée, le volume de sortie et les transcriptions complètes dépendent des éléments réellement exposés par le Bot et restent à valider. |
| Historique et paramètres | L’historique et les réglages sont accessibles depuis l’application officielle Grok Bot. |

Les mises à jour de Grok Bot peuvent changer les libellés et la structure que le service utilise. La progression complète d’une réponse et les échanges hors de la partie visible sont à vérifier séparément. L’onde de dictée réagit uniquement quand Android fournit une valeur d’amplitude.

Une mesure ponctuelle sur la montre pendant le test du panneau a relevé environ 490 Mio de mémoire PSS pour Grok Bot et 38 Mio pour Oxtak. Il reste à mesurer le CPU, la batterie, les reconnexions audio et les performances face à la WebView selon un protocole identique.

## Compiler

Depuis la racine de Watch-Oxtak, avec le SDK et le JDK configurés dans Android Studio.

```powershell
.\watchface\gradlew.bat -p grok-native/official-bridge-poc assembleDebug --offline
```

APK généré dans `grok-native/official-bridge-poc/build/outputs/apk/debug/OxtakGrokProbe-debug.apk`. Une mise à jour utilise la même clé de signature que l’installation précédente. Si la clé de débogage du poste est différente, Gradle utilise la clé d’équipe lorsqu’elle se trouve dans `cles/debug.keystore` à la racine du dépôt.

[Liens profonds de Grok Bot](https://docs.grok.com/grok-bot/deep-links)
