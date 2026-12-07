# EURO CLUTCH

Enregistreur de gameplay Android natif (Free Fire en priorité) : capture matérielle, audio du jeu + micro, BLACK BOX, marqueurs de moments forts, montage vertical 9:16 pour TikTok.

## v0.4.2
- Correctif « pas de clip » : le fichier REC ne dépend plus du son du jeu pour être créé (amorce audio + attente limitée à 3 s)
- Témoin plus visible : point de 22 dp quasi opaque, rouge pendant un REC

## v0.4.1
- Anti-fermeture en arrière-plan : verrou de réveil pendant la session, demande d'exclusion de l'optimisation batterie, service qui survit à la fermeture de l'app, guide des réglages constructeur dans l'app

## v0.4.0
- Nouveau design : écran principal centré sur un gros bouton REC / STOP, pastille d'état (PRÊT / REC EN COURS), réglages repliés dans des cartes, liste de clips en cartes

## v0.3.3
- Zéro tap pendant le jeu : un seul REC pour tout le match, moments forts détectés automatiquement, montage après la partie
- Le témoin flottant est un simple point non cliquable (plus de REC/clip déclenchés par accident) ; option pour le rendre cliquable

## v0.3.2
- Clip ⚡ : enregistre les secondes AVANT le tap (BLACK BOX) et 5/10/20 s APRÈS, pour ne plus couper la fin de l'action
- Plus de doublons : pendant un REC, ⚡ pose un marqueur au lieu de créer un second fichier ; un second tap pendant la sauvegarde est ignoré
- Mises à jour : clé de signature fixe et numéro de version automatique

## v0.3
- Montage TikTok 9:16 avec fond flouté : le jeu reste net au centre dans ses vraies proportions, flou en haut et en bas
- Trois styles au choix : fond flouté, recadré plein écran, bandes noires

## v0.2
- Moteur MediaCodec (H.264 ou HEVC) + MediaMuxer, encodage 100 % matériel
- Profils : FLUIDE 720p30, ÉQUILIBRÉ 720p60, HD 1080p60 (CBR, priorité temps réel)
- Audio : son du jeu (AudioPlaybackCapture, marche avec casque) + micro, mixés en une piste AAC, volumes réglables
- BLACK BOX : tampon circulaire en mémoire (15/30/60/90 s), un tap sauve les derniers instants
- REC activable/désactivable en cours de session sans refaire l'autorisation
- Marqueurs : manuel (bulle ou notification) + détection automatique des pics audio
- Thermique adaptatif : le débit baisse si le téléphone chauffe
- Bulle flottante : REC / CLIP / MARQUEUR / STOP
- Montage auto : coupe autour des marqueurs (-10 s / +3 s), format 1080x1920, export dans Movies/EURO CLUTCH/TikTok

## Limites connues
- Certains jeux bloquent la capture audio (AudioPlaybackCapture) : l'app prévient si le son du jeu reste muet.
- La bulle flottante peut apparaître dans la vidéo (petite et semi-transparente). Option pour la désactiver ; les actions restent dans la notification.
- Capture en paysage par défaut (jeux). Réglable en portrait.

## Roadmap
- Lecture du kill-feed (ML Kit) pour la détection de clutch
- Sous-titres et musique
- Synchronisation Cloudflare (R2 / dashboard)

## Build
GitHub Actions construit l'APK debug automatiquement (artefact EURO-CLUTCH-debug).
