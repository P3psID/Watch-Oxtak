# Clavier Internet via Shopify

Le clavier accepte un texte saisi sur le téléphone par session, jusqu’à 2 048 unités UTF-16. Il préserve les retours à la ligne si le champ de la montre est multiligne. Sur la montre, **Confirm** confirme l’insertion dans le champ qui a ouvert la session. La session dure jusqu’à deux minutes et se ferme quand on quitte le champ ou que l’écran s’éteint.

## Vérification locale

Depuis le dossier `oxtak-keyboard` avec Node installé, lancer `node --test relay/server.test.mjs`. Pour prévisualiser la page sans compte Shopify, démarrer `node relay/server.mjs` et ouvrir `http://127.0.0.1:8787` sur le PC. Le test automatisé fournit une session fictive et exerce le chiffrement du navigateur.

## Relais et route Shopify

1. Déployer le dossier `oxtak-keyboard` sur un hébergement Node avec HTTPS. Commande de démarrage `node relay/server.mjs`. Configurer `OXTAK_PUBLIC_ORIGIN` avec l’origine HTTPS de l’hébergement, sans barre finale. Configurer `OXTAK_STOREFRONTS` avec l’origine exacte de la boutique qui rend la page. Pour un essai, utiliser une seule instance, car les sessions sont en mémoire.
2. Sur une boutique Shopify de développement, installer une app munie du scope `write_app_proxy`. Régler le proxy avec le préfixe `apps`, le sous-chemin `keyboard`, et la cible HTTPS de l’hébergement suivie de `/shopify/keyboard`. Déclarer l’origine HTTPS du relais dans `network_access.allowed_sources` de l’app Shopify. La page du proxy est publique et fixe. Elle ne lit aucune donnée de la boutique.
3. Compiler le clavier avec les deux adresses ci-dessous. Remplacer les valeurs d’exemple par l’hébergement HTTPS et l’URL Shopify réels. Si la page finale est celle de `oxtak.com`, la valeur par défaut de `oxtakRelayPage` est déjà `https://oxtak.com/apps/keyboard`.

```powershell
.\gradlew.bat assembleDebug "-PoxtakRelayOrigin=https://relay.example.com" "-PoxtakRelayPage=https://example.myshopify.com/apps/keyboard"
```

Ouvrir un champ de texte, d’e-mail, d’adresse web ou de mot de passe sur la montre et choisir **Use Oxtak Keyboard**. Scanner le QR code avec le téléphone, saisir du texte et toucher **Send to watch**. Sur la montre, toucher **Confirm** et vérifier que le texte saisi apparaît dans le champ d’origine. Vérifier qu’un changement de champ empêche l’insertion et que la saisie fonctionne sur deux réseaux différents.

Pour un mot de passe ou un PIN, le QR code ouvre directement la page HTTPS du relais. Cette page applique la politique de sécurité du contenu du relais et masque la saisie sur le téléphone.

[Documentation Shopify sur les App Proxies](https://shopify.dev/docs/apps/build/online-store/app-proxies)
