# 🎵 WinJukeBox v0.9 - Guide d'Utilisation

Bienvenue dans WinJukeBox, votre gestionnaire de musique personnel conçu pour transformer votre collection de fichiers audio en une bibliothèque numérique élégante et intelligente.

## 🚀 Mise en route rapide

1. **Lancement** : Exécutez le serveur (généralement `python server.py`).
2. **Accès** : Ouvrez votre navigateur sur `http://localhost:8000`.
3. **Configuration** : Cliquez sur l'icône ⚙️ (Paramètres) pour définir le chemin de votre dossier musique, votre email MusicBrainz et votre clé API AcoustID.
4. **Indexation** : Lancez un **Deep System Scan** pour que l'application scanne et indexe toute votre musique dans la base de données.

---

## 🔍 Navigation et Recherche

WinJukeBox propose quatre modes de recherche situés en haut à gauche :
- **🎤 Artiste** : Recherche par nom d'artiste.
- **📀 Album** : Recherche par titre d'album.
- **🎵 Titre** : Recherche par nom de morceau.
- **📂 Explorateur** : Navigation directe dans vos dossiers physiques.

---

## 🏷️ Moteur de Tagging Intelligent

Si vos fichiers manquent de noms, d'artistes ou de pochettes, WinJukeBox peut les identifier automatiquement.

1. Allez dans l'**Explorateur**.
2. Les dossiers/fichiers avec des icônes d'avertissement (⚠️, 🏷️, 📷) ont besoin d'attention.
3. Cliquez sur le bouton **Info** (📄) ou **Tag** sur un dossier/fichier.
4. **Analyse Acoustique** : L'app va "écouter" le fichier pour l'identifier via AcoustID.
5. **Suggestions** : Examinez les correspondances trouvées sur MusicBrainz/Discogs.
6. **Appliquer** : Validez pour écrire les tags directement dans vos fichiers et les renommer proprement (ex: `01 - Titre.mp3`).

---

## 🎧 Lecture et Playlist

- **Lecture Immédiate** : Cliquez sur le bouton ▶ d'un morceau ou d'un album.
- **Navigation directe sur le morceau en cours** : La barre d'avancement verte affichée directement sur la ligne du morceau en cours de lecture est interactive — cliquez ou glissez (souris ou tactile) pour vous déplacer instantanément dans le titre.
- **File d'attente** : Utilisez le bouton ➕ pour ajouter des morceaux à votre playlist actuelle.
- **Panneau Playlist** : Cliquez sur l'icône liste en haut à droite pour gérer votre file d'attente (réorganiser, supprimer, vider avec modale de confirmation).
- **Sortie Audio** : Cliquez sur 🔊 dans le header pour choisir sur quel périphérique du serveur le son doit sortir.
- **Lecture Locale** : Cliquez sur l'icône 📱 pour streamer la musique directement sur l'appareil avec lequel vous naviguez (téléphone, tablette, autre PC / APK Android).

---

## 📚 Bibliothèques, Tri et Playlists Multiples

- **Tri réversible (4 critères)** : Triez vos playlists en un clic (et inversez le sens au second clic) par :
  - `A → Z` ⇄ `Z → A`
  - `🕒 Récentes` ⇄ `🕒 Anciennes`
  - `🎵 Titres ↓` ⇄ `🎵 Titres ↑`
  - `🔥 Plus jouées` ⇄ `🔥 Moins jouées` (compteur interne invisible incrémenté à chaque chargement ou ajout).
- **Chargement multiple (`+` Mix temporaire)** : Sur chaque carte de playlist, le bouton **`+`** (entre Charger et Supprimer) ajoute ses morceaux à la suite de la file en cours et passe en **mode mix temporaire verrouillé** (`Mix : ...`). Vos playlists d'origine sont protégées : les ajouts, suppressions ou vidages ne touchent alors que la file temporaire.
- **Sauvegarder le mix (💾)** : En mode mix temporaire, un bouton disquette apparaît à côté du titre dans le volet playlist pour enregistrer ce cumul en une nouvelle playlist si vous souhaitez le conserver.

---

## 🌐 Déport Intelligent & Base de Données Partagée (Multi-PC / NAS)

Si vous utilisez WinJukeBox sur plusieurs ordinateurs tout en ne gérant qu'une seule bibliothèque musicale :

- **Base centralisée (`DB_PATH`)** : Dans ⚙️ Paramètres, renseignez **Database Path** avec le chemin de votre base partagée sur NAS/réseau (UNC `\\192.168.x.x\...` ou lecteur réseau mappé).
- **File de lecture isolée par poste (`local_queue.db`)** : Chaque PC conserve sa propre file d'attente locale, son album/dossier en cours et son mode aléatoire sans interférer avec les autres appareils.
- **Cache de lecture local sur SSD** : Sur chemin réseau, WinJukeBox maintient un double cache local alternant (`local_cache_0.db` / `local_cache_1.db`) mis à jour en arrière-plan dès qu'une modification distante est détectée — garantissant des recherches et ouvertures d'albums quasi instantanées même en Wi-Fi.
- **Sécurité réseau** : Gestion automatique du mode SQLite compatible partage SMB et verrou partagé (`jukebox_scan.lock`) empêchant deux indexations simultanées depuis deux postes.

---

## ⚙️ Paramètres Avancés

- **Full Reindex** : À faire lors d'un premier lancement ou de gros changements.
- **Fast Update** : Scanne uniquement les nouveaux fichiers ajoutés (plus rapide).
- **Relais Audio** : Permet de synchroniser la lecture entre le serveur et votre navigateur.

---

*Note : Cette version 0.9 est une version de pré-diffusion. N'hésitez pas à faire des retours sur d'éventuels bugs !*
