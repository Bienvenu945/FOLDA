# FOLDA (Android natif — Java + Gradle)

Application Android native ultra légère **100 % Java + XML + Gradle**, sans TypeScript, sans CSS, sans permission et sans dépendance externe.

## Fonctionnalités

- **Écran d'accueil sobre et minimaliste** (`#0F1115` / `#16191F`), s'ouvre systématiquement à chaque démarrage.
- **Accès direct** à l'app système **Files / DocumentsUI** en mode explorateur (`Download`, `Documents`, `DCIM`, `Android/data`).
- **Raccourcis personnalisés** enregistrés localement (`SharedPreferences`) : ajout (`+`), appui long pour renommer ou supprimer.
- **Dossiers récents** mémorisés automatiquement.
- **Sélecteur des 81 langues** avec recherche en direct et support RTL (`ar`, `he`, `fa`, `ur`).
- **Bouton `i` (À propos)** dans l'en-tête avec version (`v2.0.0`), auteur (`Bienvenu`), licence Apache 2.0 et lien GitHub.
- **Tuile Quick Settings** (`FilesTileService`) et **4 raccourcis d'appui long** (`shortcuts.xml`).
- **Icône adaptative** + icône monochrome Android 13+.

## Compiler le vrai `.apk` sur GitHub Actions (sans installation locale)

1. Pousse le **contenu du dossier `android-folda/`** à la racine d'un dépôt GitHub (par exemple `Bienvenu945/documentsui-shortcut`).
2. Ouvre l'onglet **Actions** sur GitHub.
3. Lance le workflow **Build FOLDA APK** (ou pousse un commit sur `main`).
4. Télécharge l'artefact **`FOLDA-debug-apk`** (`app-debug.apk`) pour l'installer directement sur Android, ou **`FOLDA-release-unsigned-apk`** pour le signer avec ta propre clé.

## Compiler en local

Prérequis : **JDK 17**, **Android SDK Platform 35**, **Gradle 8.11.1**.

```bash
gradle assembleDebug    # app/build/outputs/apk/debug/app-debug.apk
gradle assembleRelease  # app/build/outputs/apk/release/app-release-unsigned.apk
```

## Note

Pour installer **FOLDA** à la place de l'ancienne application (`com.documentsui.shortcut`), change `applicationId` dans `app/build.gradle`. Sinon, `com.folda.launcher` s'installe côte à côte.

## Licence

Apache License 2.0
