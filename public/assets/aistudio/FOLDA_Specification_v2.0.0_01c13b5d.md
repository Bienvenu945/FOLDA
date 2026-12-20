# FOLDA — Spécification produit et technique
## Version 2.0.0 · Vision : Advanced File Manager

**Auteur :** Bienvenu  
**Licence :** Apache 2.0  
**Dépôt :** https://github.com/Bienvenu945/documentsui-shortcut  
**Plateforme :** Android natif  
**Technologies à préserver :** Java et XML (ou Kotlin/XML si le projet existant utilise déjà Kotlin)  
**Philosophie :** 100 % local, hors ligne, sans compte, sans publicité, sans télémétrie et sans serveur distant.

---

# 1. Vision du produit

FOLDA est un gestionnaire de fichiers Android avancé qui va au-delà de la simple navigation dans les dossiers. Il doit permettre à l'utilisateur de **parcourir, rechercher, organiser, analyser, prévisualiser, transformer, partager et protéger ses fichiers** depuis une interface unique.

L'explorateur reste le cœur du produit. Les fonctionnalités complémentaires doivent renforcer la gestion des fichiers et non transformer FOLDA en une suite bureautique généraliste sans cohérence.

## 1.1 Principes non négociables

- Fonctionnement local et hors ligne pour toutes les fonctions qui ne nécessitent pas explicitement une connexion entre appareils.
- Aucun compte, aucune publicité, aucune télémétrie et aucun serveur distant.
- Aucune collecte ni transmission automatique de données.
- Aucun bouton décoratif présenté comme une fonction opérationnelle.
- Aucune permission large demandée sans nécessité démontrée.
- Utilisation prioritaire du Storage Access Framework (SAF) et des API Android officielles.
- Préservation de l'architecture, du langage et des fonctionnalités existants.
- Les limites imposées par Android doivent être expliquées honnêtement.
- Les traitements lourds doivent être asynchrones, annulables et accompagnés d'une progression.
- Une fonctionnalité ne doit être déclarée terminée qu'après implémentation et vérification.

## 1.2 Positionnement

**FOLDA — Advanced Local File Manager**

Une boîte à outils complète centrée sur les fichiers : explorateur, recherche avancée, analyse du stockage, aperçu, archives, PDF, médias, édition de texte, partage et protection locale.

---

# 2. Identité visuelle

## 2.1 Palette

| Token | Valeur |
|---|---|
| `background` | `#0F1115` |
| `surface` | `#16191F` |
| `surface-hover` | `#1D2129` |
| `border-subtle` | `rgba(255,255,255,0.08)` |
| `border-strong` | `rgba(255,255,255,0.16)` |
| `foreground` | `#F3F4F6` |
| `muted` | `#9CA3AF` |
| `subtle` | `#6B7280` |
| `primary` | `#E5E7EB` |
| `primary-foreground` | `#0F1115` |
| `danger` | `#EF4444` |

## 2.2 Typographie

- Police sans-serif moderne : Plus Jakarta Sans ou Manrope.
- Ne jamais utiliser JetBrains Mono pour l'interface générale.
- Chiffres tabulaires pour tailles, compteurs et dates lorsque possible.
- Police monospace système uniquement pour les aperçus et l'édition de code/texte.
- Prévoir une hiérarchie typographique cohérente.

## 2.3 Formes et animations

- Cartes : rayon de 12 dp.
- Boutons et champs : rayon de 8 dp.
- Modales et bottom sheets : rayon supérieur de 16 dp.
- Transitions sobres de 140 à 180 ms.
- Effet de pression léger, autour de `scale(0.985)`.
- Respecter les préférences système de réduction des animations.
- Support RTL complet.
- Respecter les insets et les zones système Android.

## 2.4 Niveau de finition

Le rendu doit être comparable à celui d'une application premium conçue avec HTML/CSS, tout en restant Android natif. Personnaliser les composants : ne pas conserver l'apparence Material par défaut lorsqu'elle contredit l'identité FOLDA.

Centraliser les tokens, composants, styles, dimensions, formes et animations dans un Design System réutilisable.

---

# 3. Contraintes d'architecture Android

## 3.1 Audit obligatoire avant modification

Avant toute intervention, inspecter le dépôt et identifier :

1. Le langage réellement utilisé : Java, Kotlin ou les deux.
2. Le système d'interface : XML/Android Views, Jetpack Compose ou hybride.
3. Les versions de Gradle, Android Gradle Plugin, SDK et dépendances.
4. L'architecture actuelle et les responsabilités des classes.
5. Les fonctionnalités déjà opérationnelles.
6. Les permissions déclarées et leur justification.
7. Les contraintes de compatibilité Android.

**Ne pas migrer Java vers Kotlin, XML vers Compose, ni remplacer l'architecture sans autorisation explicite.**

Si le projet est Java/XML, conserver Java/XML. Si Kotlin est déjà utilisé, le conserver. Dans un projet hybride, respecter les conventions existantes.

## 3.2 Architecture logique cible

Adapter cette proposition à l'architecture réellement présente, sans imposer une réécriture :

```text
app/
├── core/
│   ├── design/
│   ├── files/
│   ├── permissions/
│   ├── storage/
│   ├── database/
│   ├── workers/
│   └── utils/
├── feature/
│   ├── home/
│   ├── explorer/
│   ├── search/
│   ├── shortcuts/
│   ├── preview/
│   ├── storage_analysis/
│   ├── archives/
│   ├── pdf/
│   ├── media/
│   ├── text_editor/
│   ├── transfer/
│   ├── vault/
│   └── settings/
└── data/
    ├── local/
    ├── repository/
    └── preferences/
```

Les noms et la structure peuvent être adaptés au projet existant. L'objectif est la séparation des responsabilités, pas la multiplication artificielle des modules Gradle.

## 3.3 Traitements

- Utiliser des traitements asynchrones adaptés à la durée des opérations.
- Prévoir progression, annulation et gestion des erreurs.
- Éviter de bloquer le thread principal.
- Gérer les interruptions, changements de configuration et fermetures d'écran.
- Pour les tâches longues devant survivre à la fermeture de l'écran, évaluer WorkManager.
- Ne jamais charger intégralement un fichier volumineux en mémoire sans nécessité.
- Prévoir des flux (`InputStream`/`OutputStream`) et des opérations par blocs lorsque pertinent.

---

# 4. Navigation générale

Ne pas surcharger la barre de navigation avec un onglet par fonctionnalité.

## 4.1 Navigation principale proposée

1. **Accueil** — tableau de bord et accès rapides.
2. **Fichiers** — explorateur principal.
3. **Outils** — fonctions avancées de gestion et de transformation.
4. **Paramètres** — préférences, confidentialité, apparence et informations.

Les sections PDF, archives, stockage, médias et coffre-fort sont accessibles depuis Outils et depuis les actions contextuelles pertinentes de l'explorateur.

## 4.2 Barre supérieure

- Hauteur cible : 56 dp.
- À gauche : titre FOLDA, retour à l'accueil.
- À droite : bouton À propos et action principale adaptée à l'écran.
- Les actions secondaires peuvent être regroupées dans un menu.

## 4.3 Démarrage

À chaque nouveau lancement, afficher l'accueil. Ne pas rouvrir automatiquement un ancien dossier. Conserver les dossiers récents comme raccourcis consultables, sans les ouvrir automatiquement.

---

# 5. Accueil

## 5.1 Hero

- Sur-titre : « Accès local direct ».
- Titre : « Vos fichiers, sans détour. »
- Sous-titre concis présentant la gestion locale des fichiers.

## 5.2 Carte d'action principale

- « Ouvrir le stockage ».
- Bouton « Ouvrir un dossier » via SAF / DocumentsUI.
- Bouton « Ouvrir des fichiers » via sélection directe.

## 5.3 Accès rapide

Grille de deux colonnes sur mobile. Raccourcis initiaux proposés :

- Download
- Documents
- DCIM
- Android/data, uniquement si l'accès est réellement possible via les API et autorisations Android disponibles.

Chaque raccourci doit afficher un état explicite lorsqu'il est inaccessible.

## 5.4 Dossiers récents

- Afficher jusqu'à 6 dossiers sur l'accueil.
- Conserver au maximum 12 entrées localement.
- Afficher nom, nombre d'éléments si calculable, date de dernière ouverture.
- Prévoir un état vide discret.
- Ne pas présenter comme exact un nombre d'éléments qui n'a pas été calculé.

## 5.5 Autres éléments

- Accès à la gestion des raccourcis.
- Accès aux outils récemment utilisés.
- Barre de partage de l'application.
- Pied de page : « 100 % local · Hors ligne · Sans compte ».
- Signature : « Conçu par Bienvenu · v2.0.0 ».

---

# 6. Explorateur de fichiers

## 6.1 Navigation et fil d'Ariane

- Fil d'Ariane navigable.
- Bouton pour épingler le dossier.
- Actions contextuelles selon les capacités du fournisseur de documents.
- Export ZIP du dossier ou des éléments sélectionnés, avec progression.

## 6.2 Recherche interactive

Recherche instantanée, insensible à la casse et aux accents.

Raccourcis clavier avec clavier externe :

- `/` ou `Ctrl+K` : focaliser la recherche.
- `Échap` : effacer ou fermer.
- Flèches haut/bas : parcourir les suggestions et résultats.
- Entrée : ouvrir le résultat sélectionné.

Fonctions :

- Surlignage des termes correspondants.
- Recherches récentes : maximum 6, stockées localement et effaçables.
- Suggestions d'opérateurs : `ext:pdf`, `type:image`, `>5mb`, `<500kb`.
- Mots-clés multiples.
- Classement par pertinence : nom commençant par le terme, nom contenant le terme, chemin contenant le terme.

### Opérateurs

| Opérateur | Fonction |
|---|---|
| `ext:pdf` | Extension |
| `type:image` | Catégorie |
| `in:download` | Chemin ou sous-dossier |
| `>5mb` | Taille supérieure |
| `<500kb` | Taille inférieure |

Catégories supportées :

- `image`
- `doc`, `document`, `pdf`
- `media`, `audio`, `video`, `music`
- `code`, `dev`
- `archive`, `zip`
- `other`, `autre`

Unités : `b`, `o`, `kb`, `ko`, `mb`, `mo`, `gb`, `go`.

## 6.3 Filtres avancés

Panneau repliable avec compteur des filtres actifs.

### Taille

- Tous
- Petit : moins de 1 Mo
- Moyen : 1 à 10 Mo
- Grand : 10 à 100 Mo
- Très grand : plus de 100 Mo

### Date de modification

- Toutes
- Aujourd'hui
- 7 jours
- 30 jours
- Cette année

### Portée

- Dossier actuel
- Récursif, selon les autorisations et capacités du fournisseur.

### Extensions dynamiques

- Top 12 des extensions présentes.
- Compteur par extension.
- Filtres cumulables et retirables individuellement.

## 6.4 Catégories

Onglets avec compteurs dynamiques :

- Tous
- Images
- Documents
- Médias
- Code
- Archives
- Autres

Les compteurs doivent refléter les éléments effectivement accessibles et analysés.

## 6.5 Tri et affichage

Tri par :

- Nom
- Taille
- Date
- Type

Ordre croissant ou décroissant.

Modes :

- Liste : cases à cocher, nom, type, taille et date.
- Grille : deux colonnes sur mobile.

Résumé :

- Nombre de résultats.
- Taille totale calculée.
- Tout sélectionner / Tout désélectionner.
- Réinitialiser les filtres.

Prévoir une pagination ou un chargement progressif pour les dossiers contenant beaucoup d'éléments.

## 6.6 Actions sur les fichiers

Selon les capacités réelles du document/provider :

- Ouvrir.
- Prévisualiser.
- Copier.
- Déplacer.
- Renommer.
- Supprimer.
- Partager.
- Détails.
- Compresser.
- Sélection multiple.
- Sélectionner tout.
- Annuler une opération lorsque cela est techniquement possible.

Ne jamais afficher une action indisponible comme si elle allait fonctionner.

---

# 7. Aperçu rapide

Bottom sheet sur mobile :

- Hauteur maximale : 88 % de l'écran.
- Poignée en haut.
- Fermeture par clic extérieur, bouton X ou retour.
- Respect des insets.

## 7.1 Formats

- Images : affichage et zoom tactile.
- PDF : lecture locale.
- Vidéo : lecteur natif avec contrôles.
- Audio : lecteur natif avec contrôles.
- Texte et code : jusqu'à 1 Mo, monospace, copie du texte.
- Autres formats : message clair indiquant que l'aperçu n'est pas pris en charge.

## 7.2 Métadonnées

- Nom.
- Chemin disponible.
- Taille.
- Type MIME.
- Dernière modification.

## 7.3 Actions

- Enregistrer / exporter.
- Partager via le menu système.
- Copier le nom.
- Copier le chemin lorsqu'il existe.
- Compresser en ZIP.
- Ouvrir avec une autre application.

Les URI SAF ne sont pas nécessairement des chemins de fichiers classiques. Ne pas fabriquer un chemin absolu à partir d'une URI.

---

# 8. Gestion des raccourcis

Deux sections :

- Raccourcis personnalisés.
- Raccourcis système.

Actions :

- Ouvrir.
- Épingler / désépingler de l'accueil.
- Créer un raccourci personnalisé.
- Renommer.
- Supprimer.

Pour les raccourcis personnalisés, conserver les URI et permissions persistantes SAF nécessaires. Ne pas se fier uniquement à une chaîne de chemin.

Valider les entrées et empêcher toute traversée de répertoires (`..`) lorsque des chemins de fichiers classiques sont utilisés. La sécurité doit également tenir compte des URI et fournisseurs de documents.

---

# 9. Langues

Sélecteur manuel de 81 langues, avec :

- Nom natif.
- Nom anglais.
- Code de langue.
- Badge RTL si applicable.
- Recherche par nom natif, nom anglais ou code.
- Option Auto pour suivre la langue système.
- Application immédiate.
- Persistance locale.

La liste des 81 langues doit être fournie et vérifiée. Ne pas inventer des traductions. Prévoir une stratégie de fallback pour les chaînes non traduites.

---

# 10. À propos

Afficher :

- Icône FOLDA.
- Nom FOLDA.
- « 100 % local · Hors ligne · Sans compte ».
- Description courte.
- Version : v2.0.0.
- Auteur : Bienvenu.
- Licence : Apache 2.0.
- Bouton GitHub : https://github.com/Bienvenu945/documentsui-shortcut
- Bouton Fermer.

Ne déclarer « zéro permission » que si le manifeste et les usages réels le démontrent. Les sélections SAF déclenchent des autorisations ponctuelles accordées par l'utilisateur.

---

# 11. Modules complémentaires avancés

Ces modules doivent faire de FOLDA un gestionnaire de fichiers avancé. Ils doivent rester cohérents avec le cœur du produit et être intégrés progressivement.

## 11.1 Storage Intelligence

Objectif : comprendre et analyser le stockage accessible.

Fonctions :

- Vue de l'espace accessible et de sa répartition.
- Analyse par catégorie : images, vidéos, audio, documents, archives, code et autres.
- Classement des fichiers les plus volumineux.
- Identification des dossiers volumineux.
- Détection des doublons par empreinte cryptographique.
- Comparaison de fichiers de même nom et de même taille.
- Historique local des analyses.
- Rapport d'analyse exportable.

Contraintes :

- Ne pas prétendre analyser tout le stockage si Android ne donne accès qu'à une partie.
- Afficher la portée réelle de l'analyse.
- Le calcul d'empreintes doit être asynchrone et annulable.
- Ne jamais supprimer automatiquement un doublon.
- Demander confirmation avant toute suppression.

## 11.2 Archive Studio

Fonctions :

- Créer des archives ZIP.
- Extraire des archives ZIP.
- Parcourir le contenu d'une archive lorsque la bibliothèque utilisée le permet.
- Sélectionner certains éléments à extraire.
- Renommer l'archive.
- Afficher le contenu, la taille et le taux de compression lorsque disponibles.
- Progression et annulation.
- Gestion des archives endommagées.
- Détection des conflits de noms à l'extraction.
- Protection par mot de passe uniquement si le format et la bibliothèque choisis la prennent réellement en charge.

Ne pas annoncer le support RAR, 7z, TAR ou d'autres formats avant d'avoir intégré et testé une bibliothèque compatible. Vérifier les licences des bibliothèques.

## 11.3 PDF Studio

Fonctions à développer selon les capacités des bibliothèques retenues :

- Lire un PDF.
- Fusionner plusieurs PDF.
- Diviser un PDF.
- Extraire des pages.
- Réorganiser les pages.
- Supprimer des pages.
- Faire pivoter des pages.
- Convertir des images en PDF.
- Compresser un PDF lorsque cela est techniquement possible.
- Partager ou exporter le résultat.

Préciser les limites : certains PDF protégés, signés ou complexes peuvent ne pas être modifiables. Ne jamais garantir une compression sans perte ou une conservation parfaite des signatures.

## 11.4 Media Studio

Fonctions :

- Visionneuse d'images.
- Zoom et rotation.
- Lecture audio.
- Lecture vidéo.
- Informations de format et de dimensions.
- Métadonnées disponibles.
- Redimensionnement d'image.
- Conversion entre formats réellement pris en charge.
- Compression d'image avec aperçu du résultat.
- Extraction de miniature lorsque possible.

Préserver l'original par défaut. Toute transformation doit produire un nouveau fichier, sauf demande explicite de remplacement.

## 11.5 Text & Code Studio

Fonctions :

- Lecture et édition de fichiers TXT.
- Markdown.
- JSON.
- XML.
- CSV.
- Fichiers de code texte courants.
- Recherche et remplacement.
- Numéros de ligne.
- Coloration syntaxique si une bibliothèque adaptée est disponible.
- Validation JSON/XML.
- Comparaison de deux fichiers texte.
- Copier, enregistrer sous et partager.

Contraintes :

- Limiter la taille d'édition selon les capacités de l'appareil.
- Prévenir avant de quitter avec des modifications non enregistrées.
- Gérer explicitement les encodages.
- Ne jamais écraser silencieusement le fichier original.

## 11.6 Productivity Tools

Outils locaux :

- Générateur et lecteur de QR codes.
- Générateur de codes-barres.
- Calculateur de tailles de fichiers.
- Calculateur de hachages MD5, SHA-1 et SHA-256.
- Conversion d'unités de stockage.
- Générateur de noms de fichiers.
- Vérificateur d'extensions et de types MIME.
- Comparaison de fichiers.
- Générateur de manifeste de dossier.
- Export d'une liste de fichiers en CSV ou TXT.

Afficher les limites de chaque calcul et éviter de présenter une extension comme une preuve du type réel du fichier.

## 11.7 Private Vault

Coffre-fort local facultatif.

Fonctions :

- Importation de fichiers dans le coffre.
- Chiffrement authentifié AES-GCM.
- Dérivation de clé depuis un secret utilisateur avec une fonction adaptée et des paramètres robustes.
- Verrouillage automatique.
- Déverrouillage explicite.
- Exportation et restauration sécurisées.
- Suppression des fichiers temporaires lorsque possible.

Exigences :

- Ne jamais stocker le mot de passe en clair.
- Utiliser Android Keystore lorsque pertinent pour protéger les clés.
- Documenter les risques de perte du secret et les possibilités de récupération.
- Ne pas promettre une sécurité absolue.
- Ne pas déplacer ou supprimer l'original avant d'avoir vérifié le chiffrement et l'intégrité de la copie.
- Prévoir une stratégie de sauvegarde chiffrée.

## 11.8 Local Transfer

Fonctions :

- Partage Android via Sharesheet.
- Importation depuis d'autres applications.
- Exportation vers d'autres applications.
- Partage local entre appareils sur le même réseau, en option.
- QR code pour faciliter une connexion locale si cette fonction est implémentée.

Contraintes :

- Aucune transmission vers Internet ou un serveur distant.
- Expliquer les permissions réseau nécessaires.
- Authentifier et sécuriser les échanges locaux.
- Afficher clairement l'appareil destinataire et demander confirmation.
- Arrêter le service de transfert après usage.
- Ne pas prétendre fonctionner sans réseau si le mécanisme choisi nécessite un réseau local.

## 11.9 Device Intelligence

Afficher uniquement les informations accessibles et vérifiées :

- Version Android.
- Version de l'application.
- Espace de stockage accessible.
- Capacités de lecture/écriture accordées.
- Informations générales sur l'appareil accessibles par les API publiques.
- État des opérations en cours.
- Diagnostics des erreurs d'accès aux fichiers.

Ne pas collecter d'identifiants sensibles ni présenter des données indisponibles comme des valeurs réelles.

---

# 12. Persistance locale

## 12.1 Préférences

Utiliser SharedPreferences ou DataStore selon la technologie et l'architecture existantes pour :

- Langue.
- Tri.
- Direction du tri.
- Mode liste/grille.
- Filtres.
- Préférences d'affichage.
- Options de prévisualisation.
- Préférences de confidentialité.

## 12.2 Données

Stockage local structuré pour :

- Raccourcis.
- Dossiers récents.
- Recherches récentes.
- Historique des analyses.
- Historique des opérations, si utile.
- Préférences des modules.

Éviter de stocker inutilement des métadonnées sensibles. Permettre d'effacer les historiques locaux.

---

# 13. Permissions et compatibilité Android

## 13.1 Stratégie d'accès aux fichiers

Privilégier :

- `ACTION_OPEN_DOCUMENT`
- `ACTION_OPEN_DOCUMENT_TREE`
- `ContentResolver`
- URI `content://`
- Permissions persistantes SAF lorsque disponibles.
- `ACTION_GET_CONTENT` ou mécanismes appropriés pour l'import ponctuel.
- `FileProvider` pour partager des fichiers internes de façon sûre.

Utiliser DocumentsUI en fallback lorsque pertinent.

## 13.2 Restrictions

- Android limite l'accès à certains répertoires, notamment `Android/data` et `Android/obb`.
- L'accès dépend de la version Android, du fournisseur de documents et des autorisations accordées.
- Ne pas contourner les restrictions système.
- Ne pas demander `MANAGE_EXTERNAL_STORAGE` sans justification fonctionnelle solide et conformité aux règles de distribution.
- Les opérations de suppression ou de modification via SAF peuvent nécessiter une confirmation du système.
- Les chemins absolus ne sont pas garantis pour tous les fournisseurs.

## 13.3 Raccourcis système

Étudier :

- Raccourcis statiques ou dynamiques d'application.
- Tuile Quick Settings pour ouvrir FOLDA ou une fonction autorisée.
- Intents de partage et d'ouverture.

Ne pas garantir qu'un raccourci vers un dossier système fonctionnera sur tous les appareils.

---

# 14. Confidentialité et sécurité

- Aucune permission réseau si elle n'est pas nécessaire à une fonctionnalité explicitement activée.
- Pas de publicité.
- Pas d'analytics.
- Pas de télémétrie.
- Pas de compte.
- Pas de serveur distant.
- Pas de synchronisation automatique.
- Pas de collecte cachée.
- Minimiser les données persistées.
- Protéger les fichiers temporaires.
- Valider les noms, URI, extensions et opérations.
- Gérer les erreurs sans exposer d'informations privées.
- Ne jamais supprimer un fichier sans action explicite de l'utilisateur.
- Prévoir une confirmation pour les opérations irréversibles.

---

# 15. Qualité, performance et accessibilité

- Interface fluide sur les appareils modestes.
- Chargement progressif des listes.
- Mise en cache raisonnable des miniatures.
- Libération des ressources des lecteurs et aperçus.
- Traitement des gros fichiers par flux.
- Gestion des erreurs d'espace insuffisant.
- Support des changements de configuration.
- Accessibilité des contrôles.
- Contraste suffisant.
- Taille de texte adaptable.
- Support RTL.
- Navigation clavier de base.
- Respect des paramètres système de réduction des animations.

---

# 16. Plan de développement

Développer par étapes vérifiables. Ne pas tenter d'implémenter tous les modules en une seule opération.

## Phase 0 — Audit et fondations

- Audit du dépôt.
- Inventaire des fonctions existantes.
- Cartographie des écrans.
- Inventaire des permissions.
- Vérification des dépendances et licences.
- Proposition d'architecture compatible.
- Établissement d'une liste de tests.

**Livrable :** rapport d'audit et plan de migration sans régression.

## Phase 1 — Cœur du gestionnaire

- Design System.
- Accueil.
- Navigation.
- Explorateur.
- SAF.
- Recherche.
- Filtres.
- Tri.
- Sélection multiple.
- Raccourcis.
- Historique récent.
- Aperçu des fichiers essentiels.

**Livrable :** gestionnaire de fichiers fiable.

## Phase 2 — Gestion avancée

- Opérations de copie, déplacement, renommage et suppression selon capacités.
- ZIP.
- Détails et métadonnées.
- Storage Intelligence.
- Détection des doublons.
- Export de listes.

**Livrable :** gestionnaire avancé.

## Phase 3 — Documents et médias

- PDF Studio.
- Media Studio.
- Text & Code Studio.

**Livrable :** environnement de consultation et transformation locale.

## Phase 4 — Outils et sécurité

- Productivity Tools.
- Private Vault.
- Renforcement des permissions et de la sécurité.

**Livrable :** boîte à outils locale.

## Phase 5 — Transfert et finition

- Local Transfer.
- Tuile Quick Settings si pertinente.
- Tests de compatibilité.
- Optimisation.
- Audit de confidentialité.
- Documentation utilisateur.

**Livrable :** version candidate stable.

---

# 17. Exigences de validation

Pour chaque fonction, tenir un état explicite :

- `Non commencé`
- `En cours`
- `Implémenté`
- `Testé`
- `Bloqué`

Une fonction n'est pas considérée comme terminée parce que son écran existe.

Elle doit avoir :

1. Une action réelle.
2. Une gestion des erreurs.
3. Un état de chargement si nécessaire.
4. Un résultat vérifiable.
5. Un comportement cohérent hors ligne.
6. Un test adapté.
7. Une documentation des limites éventuelles.

Avant chaque livraison :

- Compiler le projet.
- Exécuter les tests disponibles.
- Vérifier les principales navigations.
- Tester les autorisations refusées.
- Tester les URI SAF.
- Tester les dossiers vides et volumineux.
- Tester les fichiers invalides et volumineux.
- Tester les interruptions d'opérations.
- Vérifier l'absence de régression.
- Vérifier le manifeste et les dépendances réseau.

Ne jamais prétendre qu'un test ou une compilation a réussi sans l'avoir réellement exécuté.

---

# 18. Instructions finales à l'agent de développement

Tu es responsable de la qualité technique et fonctionnelle de FOLDA.

Commence par auditer le projet réel. Ne modifie aucun fichier avant d'avoir compris son architecture.

Respecte les règles suivantes :

- Préserve le langage et le système d'interface existants.
- Ne réécris pas l'application sans nécessité démontrée.
- Ne supprime aucune fonction existante.
- Ne crée pas de fausses données pour simuler une fonction.
- Ne laisse pas de boutons sans comportement.
- N'invente pas de dépendances ou de capacités Android.
- Vérifie les licences des bibliothèques.
- Privilégie les API Android officielles.
- Documente les limites techniques.
- Procède par petits changements testables.
- Fournis un compte rendu des fichiers modifiés et des tests exécutés.

**Résultat attendu :** FOLDA doit être un gestionnaire de fichiers Android puissant, élégant, modulaire, fiable et respectueux de la vie privée. Toutes les fonctions doivent rester cohérentes avec sa mission principale : donner à l'utilisateur un contrôle local, pratique et avancé sur ses fichiers.
