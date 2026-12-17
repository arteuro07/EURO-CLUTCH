# EURO CLUTCH PRO VFX — CINEMA

Moteur de post-production séparé de l'application Android. Il ne modifie pas la capture, BLACK BOX, les marqueurs ni le montage natif existants.

## Traitements réellement exécutés

1. Décodage vidéo et échantillonnage OpenCV.
2. Analyse du mouvement par flot optique Farnebäck, différence inter-images et netteté Laplacienne.
3. Scoring, regroupement et sélection automatique des séquences d'action.
4. Écriture d'un rapport d'analyse JSON et d'une timeline OpenTimelineIO (.otio).
5. Recadrage vertical 1080×1920, étalonnage contraste/saturation, accentuation, extraction et fusion d'arêtes néon, vignettage et réduction de bruit.
6. Encodage H.264 haute qualité + audio AAC normalisé par FFmpeg.

## Lancement GitHub

Actions → **EURO CLUTCH PRO VFX — CINEMA** → Run workflow. Fournir une URL HTTPS de téléchargement direct vers le MP4. Le rendu et le fichier OTIO sont disponibles dans les artefacts de l'exécution pendant 7 jours.

## Limites honnêtes de cette première livraison

- L'analyse est automatique, mais elle ne prétend pas reconnaître avec certitude les kills, les headshots ou les emotes : elle détecte les passages visuellement actifs.
- L'isolation du personnage par SAM 2, les trails 3D Blender et l'interpolation RIFE ne sont pas encore activés dans ce premier moteur. Ils nécessitent des poids de modèles, une validation de compatibilité et des temps CPU importants. Aucun modèle fictif ou effet simulé n'est présenté comme une segmentation IA.
- Le workflow attend un lien HTTPS direct. L'intégration automatique de l'application Android avec Cloudflare R2 (upload signé puis déclenchement du workflow) est une étape distincte.
- Les runners GitHub gratuits sont limités en temps et en ressources ; une longue vidéo peut dépasser la fenêtre d'exécution. Le profil CINEMA privilégie la qualité au temps.
