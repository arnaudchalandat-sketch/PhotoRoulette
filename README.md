# Photo Roulette

[![Une roulette pleine de monstres à côté du logo Photo Roulette](docs/partage.png)](https://arnaudchalandat-sketch.github.io/PhotoRoulette/)

Le jeu Android entre potes : chacun met des photos de sa galerie en jeu, une sort au hasard, et il faut deviner à qui elle est. Plus tu réponds vite, plus tu marques.
**[Télécharger l'APK](https://github.com/arnaudchalandat-sketch/PhotoRoulette/releases/latest/download/PhotoRoulette.apk)** · [Site du jeu](https://arnaudchalandat-sketch.github.io/PhotoRoulette/) · [Toutes les versions](https://github.com/arnaudchalandat-sketch/PhotoRoulette/releases)

Android 8 ou plus. Gratuit, sans pub, sans compte et sans service Google.

## Le jeu

- De 2 à 10 joueurs, chacun sur son téléphone, avec un code à 6 caractères, un lien ou un QR code
- De 3 à 20 photos jouées par joueur, tirées en secret parmi une quinzaine de photos proposées. Des autres, une seule est envoyée en secours, pour un départage. Le chef peut désactiver cette surprise, ou cacher combien de photos seront jouées
- Cinq ambiances prêtes (Classique, Rapide, Chaos, Simple, Picante) ou des règles sur mesure, modifiables dans le salon
- 24 manches spéciales, activables une par une :
  - classiques : photo floue, photo zoomée, noir et blanc, 2 secondes
  - vue brouillée : puzzle, tête en bas, trou de serrure, négatif, l'effeuillage
  - sous pression : sprint, la bombe, sang-froid, premier servi, clin d'œil
  - points de folie : quitte ou double, pickpocket, jackpot, Robin des Bois, seul contre tous
  - coups bas : le piège, votes en direct, procès populaire, bouc émissaire, bal masqué
- Bonus de rapidité, de série et de photo introuvable, dernière manche doublée, départage, titres de fin
- Deux équipes, réactions, votes affichés, pause, rôle de chef à passer
- Photos seules, vidéos seules ou les deux ; 15 secondes au plus par vidéo, sans 4K ni HDR, et 5 vidéos par joueur dans une partie de vidéos
- Avant l'envoi : relancer une photo ou plusieurs, puis une dernière vérification
- Mises à jour téléchargées et installées depuis l'appli, avec l'accord du joueur ; Android vérifie la signature
- Groupes d'amis qui gardent le même salon, statistiques sur le téléphone
- Retour dans la partie après une coupure, et bouton Rejouer à la fin
- Avatars monstres ou photo de profil
- Français et anglais, thème sombre, symboles pour daltoniens, texte plus grand, animations réduites, économie de données

## Vie privée

Les photos et vidéos sont chiffrées sur le téléphone avant l'envoi (AES-256-GCM). La clé de la partie passe d'un téléphone à l'autre par un échange ECDH P-256 : le serveur ne transporte que des données chiffrées. Les photos sont supprimées à la fin de la partie, ou après 5 minutes sans joueur. La position GPS, la date et le modèle du téléphone sont retirés avant l'envoi.

Les limites, pour être honnête :

- Le serveur transmet les clés publiques et les joueurs ne les comparent pas entre eux. Un serveur modifié par un attaquant pourrait donc s'intercaler dans l'échange.
- Pendant la partie, le serveur connaît les pseudos, les scores et les horaires. Une empreinte de l'adresse IP reste en mémoire pour limiter le nombre de parties créées par heure.
- Si le chef autorise les captures d'écran, les joueurs ne sont prévenus d'une capture que sur Android 14 ou plus.
- Un bug signalé depuis les réglages est envoyé avec la version de l'appli, celle d'Android et le modèle du téléphone, sans le pseudo. Les 50 derniers sont gardés.
- En cas d'erreur du serveur, il garde le nom technique de l'erreur, sans contenu ni joueur.
- Rien n'empêche un joueur de photographier son écran avec un autre appareil.
- Ce code n'a pas été audité par un tiers.

## Organisation

| Dossier | Contenu |
| --- | --- |
| `app/src/main` | L'application Android, en Java, sans bibliothèque externe |
| `app/src/public`, `app/src/owner` | Avec ou sans la clé du propriétaire, qui fait apparaître le suivi du serveur |
| `relay/` | Le serveur : Cloudflare Workers et Durable Objects |
| `docs/` | Le site, sans outil de compilation ni dépendance |
| `tools/` | Joueur simulé, pilotage de l'émulateur, connexion lente |
| `licences/` | Licences des polices |

## Compiler l'application (Windows)

Il faut :

1. le SDK Android avec `build-tools 37.0.0` et la plateforme `android-37.1` ;
2. un JDK 17 décompressé dans `tools/jdk17/` ;
3. un mot de passe de signature de ton choix dans `signature/mot-de-passe.txt`.

```powershell
.\build-windows.ps1
```

La clé de signature est créée au premier lancement. L'APK arrive dans `dist/PhotoRoulette.apk`. Garde une copie du dossier `signature/` : sans lui, impossible de publier une mise à jour qui s'installe par-dessus. Une clé différente de l'officielle donne une application qu'Android refuse d'installer par-dessus la version de ce dépôt.

L'adresse du serveur se change dans [`GameServer.java`](app/src/main/java/org/francestudent/photoroulette/GameServer.java).

## Lancer le serveur

```sh
cd relay
npm ci
npm test       # parties complètes sur un serveur local
npx wrangler deploy   # mise en ligne sur ton compte Cloudflare
```

Le secret facultatif `OWNER_HASH` (SHA-256 de la clé du propriétaire) ouvre la route `/admin`. Le premier téléphone qui s'en sert est le seul accepté ensuite ; changer la clé annule ce lien.

## Publier une version

1. Changer `$Code` et `$Name` en haut de `build-windows.ps1`, ajouter la version dans `News.java`, puis compiler.
2. Créer la release GitHub avec `PhotoRoulette.apk`, exactement sous ce nom : le site et l'application pointent dessus.
3. Mettre à jour la version et l'empreinte SHA-256 dans `docs/index.html`.
4. Mettre à jour `LATEST_CODE` et `LATEST_NAME` dans `relay/wrangler.jsonc`, puis redéployer : les anciennes versions proposent alors la mise à jour.

## Licences

Les polices [Lilita One](licences/LilitaOne-OFL.txt) et [Fredoka](licences/Fredoka-OFL.txt) sont sous licence SIL Open Font License 1.1. Aucune licence n'a été choisie pour le reste du code.
