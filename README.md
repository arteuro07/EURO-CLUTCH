# EURO CLUTCH PRO VFX

**Application web de post-production gameplay — profil CINEMA / QUALITY.** Ce dépôt est désormais orienté navigateur et moteur de rendu cloud. Il ne produit plus d'APK.

## Architecture
- Interface web mobile-first : importer un gameplay, suivre le rendu et télécharger le master.
- Cloudflare Worker + Workers Static Assets : hébergement et API.
- Cloudflare R2 : stockage privé des sources, rendus et statuts.
- GitHub Actions : exécution asynchrone du moteur.
- OpenCV : flot optique Farnebäck, différence inter-images, netteté et scoring.
- OpenTimelineIO : export de timeline.
- FFmpeg : recadrage 9:16, étalonnage, contours néon, vignettage, débruitage et encodage.

## Configuration
Créer un bucket R2 nommé euro-clutch-media. Déployer le Worker avec Workers Static Assets. Configurer les secrets Worker GITHUB_TOKEN (token GitHub autorisé à déclencher les workflows du dépôt) et RENDER_SECRET (secret aléatoire fort). Variable Worker : GITHUB_REPOSITORY=arteuro07/EURO-CLUTCH.

Configurer les secrets GitHub Actions PRO_VFX_WORKER_URL (URL HTTPS du Worker) et PRO_VFX_RENDER_SECRET (même valeur que le secret Worker RENDER_SECRET).

Protéger l'interface avec Cloudflare Access avant exposition publique. Configurer une règle Access pour protéger le site et les routes /api/*, mais laisser /internal/* en bypass Access : ces routes sont protégées par le secret RENDER_SECRET et utilisées uniquement par GitHub Actions. Ne jamais exposer le secret dans le navigateur.

## Utilisation
Ouvrir l'URL du Worker sur Android, choisir une vidéo puis lancer le rendu. Le Worker stocke la source dans R2 et déclenche GitHub Actions. Le moteur analyse les séquences et rend le montage vertical. Le fichier final est ensuite récupérable depuis le navigateur.

## Limites de cette version
- Upload web limité à 80 Mo ; un upload multipart R2 sera nécessaire pour les gros fichiers.
- Les runners GitHub Actions sont CPU et soumis aux quotas/temps d'exécution ; aucun GPU n'est garanti.
- L'analyse détecte les séquences visuellement actives ; elle ne certifie pas kills/headshots.
- SAM 2, les passes 3D Blender et RIFE ne sont pas encore intégrés au rendu actif.
- Les vidéos sont conservées dans R2 ; configurer une règle de cycle de vie pour leur expiration.

Le moteur est dans pro-vfx/. Le frontend est dans public/, l'API dans src/worker.js, la configuration Cloudflare dans wrangler.jsonc.
