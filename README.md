# Xeq — égaliseur graphique global pour Android (Android 15)

Nb : repositorie entierrement vibe codé opencode+qwen 3.8

EQ 10 bandes + pre-gain + bass-boost + loudness + balance, qui reste actif en tâche de
fond et s'applique à l'audio **des autres applications**, avec presets custom et
associations preset → type de sortie (haut-parleur, enceinte Bluetooth par nom).

## Capture

![Interface de Xeq sur Android 15](docs/screenshot.png)

La carte Status (état actif / bypassé, sortie courante), les presets, et la courbe 10 bandes avec
la ligne orange = courbe réellement appliquée sur les bandes de l'appareil.

## Comment ça marche (sans root)

L'app n'enregistre pas l'audio et ne fait pas de proxy : elle installe un effet
`android.media.audiofx.DynamicsProcessing` sur **l'audio session `0`**, c'est-à-dire le
mix de sortie global d'Android. Tous les flux audio des autres apps passent par cet effet.

- permission normale `MODIFY_AUDIO_SETTINGS` (aucune autre permission, pas de root)
- un **foreground service** maintient l'effet vivant
- l'effet est **ré-enregistré** quand la sortie change (haut-parleur ⇄ Bluetooth ⇄ USB)
- un **Quick Settings tile** permet de l'activer/désactiver sans ouvrir l'app

Limite honnête : le chemin « session globale » est **dépendant du constructeur** (OEM).
Sur les appareils où l'effet global n'est pas exposé, l'app bascule en mode *app-scoped*
(elle ne traite que son propre flux) et l'UI l'indique clairement. Les chemins audio qui
contournent le mixeur normal (certains HAL vendor) ne sont pas affectés.

## Possession de l'effet (contrôle)

Un effet audio n'a qu'**un seul propriétaire** côté AudioFlinger : `EffectBase::addHandle()`
insère les handles par priorité décroissante et ne donne le contrôle qu'au premier. Un handle
sans contrôle peut lire les paramètres mais pas les écrire, et `EffectHandle::enable()` /
`command()` renvoient `INVALID_OPERATION` — ce que `AudioEffect.checkStatus()` traduit par le
message **« AudioEffect: invalid parameter operation »**. Ce n'est donc pas une valeur de
paramètre invalide, c'est une perte de contrôle.

Conséquence pratique : si une autre app (par exemple un égaliseur déjà installé, ou un effet
son du constructeur) possède l'effet sur la session 0, Xeq ne peut rien appliquer.

Ce que fait l'app :
- elle demande la priorité normale (`0`), puis la priorité haute (`100`) pour reprendre la main ;
- elle expose l'état réel dans la carte *Status* : `Path`, `Control`, `Effect listé par le HAL` ;
- elle s'enregistre via `setControlStatusListener()` et réapplique le preset dès que le
  contrôle revient ;
- si le contrôle reste hors de sa portée, elle affiche `NO_CONTROL` et invite à fermer les
  autres apps d'égalisation.

Il n'existe pas de `AudioEffect.setPriority()` publique : la priorité se choisit seulement à la
construction, et rien ne permet de forcer un autre client à rendre le contrôle.

## Nombre de bandes

`DynamicsProcessing` fixe le nombre de bandes à la création (`Config.Builder`).
L'app demande **10 bandes**, puis **relit le nombre réellement alloué** par l'implémentation
du device (le HAL AIDL plafonne à 32). La courbe des 10 points de contrôle est
**interpolée en fréquence** sur les bandes réelles du device : si le device donne 8 bandes
ou 31 bandes, la courbe de l'utilisateur est respectée.

## Quatre pièges de l'API DynamicsProcessing (corrigés après tests sur téléphone)

1. **Unités** : tous les gains et seuils de `DynamicsProcessing` sont en **dB**, pas en
   millibels (le framework envoie le float tel quel). Passer `db * 1000` multiplie le gain par
   1000 → saturation immédiate.
2. **Un objet `Config` lu par un getter est une copie locale** : `channel.setInputGain(x)` ou
   `eq.setEnabled(true)` ne change rien dans l'effet. Il faut appeler le setter correspondant
   (`setInputGainbyChannel`, `setPreEqByChannelIndex`, `setMbcByChannelIndex`,
   `setLimiterByChannelIndex`) pour que la valeur parte au HAL.
3. **Une bande avec `enabled = false` est mise à zéro, pas court-circuitée** (documenté dans
   la javadoc). Avec les bandes MBC désactivées quand loudness = 0, la sortie entière devient
   silencieuse au bout d'un moment. Les bandes restent donc **activées et rendues neutres**
   (gain 0, ratio 1, seuil 0, noise gate à -128 dB).
4. **La fréquence de coupure d'une bande est validée par l'effet** : l'implémentation AOSP refuse
   une bande hors de sa plage (`kCapability.minCutOffFreq = 220`, `maxCutOffFreq = 20000` ; les
   versions récentes 0–192000). Une config refusée est **abandonée entièrement, gain compris**.
   L'app forçait les bandes sur 31 / 62 / 125 Hz : ces écritures étaient refusées, donc **le bass
   boost ne faisait rien** et les gains des basses fréquences étaient perdus.

   Maintenant : l'app tente l'alignement, et **si l'effet refuse il garde la fréquence du device**
   et envoie le gain sur cette bande. Les fréquences affichées dans l'UI sont celles que l'effet
   accepte, et une écriture refusée est marquée dans la carte **Verification**.

Deux précautions de gain staging :
- **auto-gain** : si `pre-gain + gain maximal d'une bande > 0 dBFS`, l'app compense sur l'étage
  d'entrée pour ne pas clipper (désactivable dans l'UI, valeur affichée) ;
- le **limiter** est un filet de sécurité (seuil -1 dBFS, ratio 10), plus un compresseur :
  un seuil calculé sur la tête disponible écrasait le signal en permanence.

## Corrections après tests sur téléphone (2e itération)

- **Loudness** : la courbe est maintenant un contour **exact** ajouté sur les bandes EQ, avec des
  ancres en fréquence et un lissage cosinus : 20 Hz → +7, **100 Hz → +8**, 300 Hz → +3,
  1000 Hz → 0, 3000 Hz → +2, **10 kHz → +6**, 16 kHz → +6, 20 kHz → +5 dB à 100 %.
  L'étage MBC est laissé neutre : un compresseur réduirait précisément ces gains. Les valeurs
  affichées dans l'UI sont les gains réellement envoyés.
- **Balance** : canal 0 = gauche, canal 1 = droite, ±6 dB, valeur positive = droite (convention
  habituelle). Readout par canal, bouton **return to center**. Rien n'est appliqué sur une sortie
  mono (hp du téléphone) : l'UI l'indique.
- **Enable / Bypass** : le bouton applique maintenant immédiatement, et bypass garde le handle de
  l'effet en appelant `setEnabled(false)` — le libérer rendrait le contrôle à un autre client.
- **Sliders** : cible plus grande, tap pour poser la valeur, glisser pour déplacer,
  **double tap = retour à 0**, pas de 0,5 dB pour que la valeur ne tremble pas sous le doigt.
- **Le défilement de la page ne vole plus le geste** : les sliders et les points du graphe lisent
  les événements dans la passe `PointerEventPass.Initial` et les consomment. Cette passe est
  traitée avant la passe `Main` où le `verticalScroll` du parent agit, donc le parent voit le
  changement déjà consommé et ne défile pas. Sur le graphe on ne consomme que quand un point est
  réellement attrapé : glisser ailleurs sur le graphe fait toujours défiler la page.
- **Fréquences affichées** : `UI_BAND_FREQS` sont les centres d'octave ISO (31,5 → 31,
  63 → 62, 125, 250, 500, 1 k, 2 k, 4 k, 8 k, 16 k). Quand le device alloue exactement 10 bandes,
  l'UI affiche **les fréquences réelles des bandes du device** ; sinon elle annonce que la courbe
  est interpolée. Le graphe montre en orange la courbe réellement appliquée (bass + loudness).

## 3e itération : lecture en retour (readback)

- Les getters de `DynamicsProcessing` renvoient une **copie locale** de ce que l'app a envoyé, pas
  l'état du HAL : `getParameter` n'est pas dans l'API publique. Le seul signal fiable est
  l'exception que le framework lance quand l'effet répond avec un status autre que `SUCCESS`
  (`checkStatus`). D'où `AudioEngine.effectiveFreqs` / `appliedGains` / `rejectedBands`, alimentées
  à chaque écriture : les gains sont calculés sur la fréquence **acceptée**, pas sur le label de l'UI.
  La carte de vérification a été retirée de l'UI sur demande ; le readback reste dans l'engine.
- L'UI affiche les fréquences réelles des bandes quand le device en donne 10, sinon elle annonce
  l'interpolation. Elle avertit aussi quand **aucune bande n'existe sous la fréquence du bass
  boost** : un shelf ne peut pas être construit sous la première bande.
- La carte Status est réduite à l'essentiel : état actif/bypassé, sortie courante, et une ligne
  d'avertissement uniquement quand rien ne peut être appliqué (effet non démarré, contrôle perdu,
  erreur). Les lignes de diagnostic (path, priorité, canaux, root) ont été retirées.
- L'artefact installable est **`Xeq.apk`** à la racine du projet (copie du `app-release.apk` par
  le script de build, `outputFileName` n'étant pas disponible dans le bloc `android {}` du DSL Kotlin).

## Presets : remise à zéro, export, import

- `reset to 0` remet le preset courant à plat (courbe, pre-gain, bass, loudness, balance).
- **Export / import** d'un fichier JSON unique contenant l'état complet (presets + règles de
  correspondance), via `ActivityResultContracts.CreateDocument` / `OpenDocument`. Le fichier est
  le même format que le stockage interne (`Store.kt`), donc un export peut être ré-importé.
- Le `delete` des règles de correspondance était du texte non cliquable : c'est maintenant un
  élément cliquable qui retire la règle.

## Correspondance des presets avec la sortie

`AudioManager.registerAudioDeviceCallback` → `AudioDeviceInfo.type` + nom du device
Bluetooth (`BluetoothDevice.getRemoteName()`, permission `BLUETOOTH_CONNECT`).
Une règle = `(type de sortie, motif de nom)` → preset. À la connexion d'un device, la
première règle qui matche est appliquée.

## Visualisation

- **courbe EQ** interactive (points déplaçables, échelle log) : c'est la seule visualisation de
  l'app. Le spectre en direct (`AudioPlaybackCapture`) a été retiré — il imposait `RECORD_AUDIO`
  + le consentement `MediaProjection`, et un lecteur peut refuser la capture
  (`FLAG_AUDIO_USAGE_UNCOPYABLE`), ce qui rendait la fonction inutilisable une grande partie du
  temps. L'EQ n'a jamais eu besoin de ces autorisations : il écrit des paramètres sur l'effet.

## Build

Le jar du wrapper n'est pas inclus (Android Studio fournit son propre Gradle). En ligne de
commande, avec Gradle 8.9 + JDK 17 :

```
$env:JAVA_HOME='<jdk-17>'
# le SDK est lu depuis local.properties (sdk.dir=...), platforms;android-35 + build-tools;34.0.0
gradle --no-daemon :app:assembleRelease
```

APK signée et installable : **`Xeq.apk`** à la racine du projet (copie de
`app/build/outputs/apk/release/app-release.apk`, vérifiée avec `apksigner verify`).
(clé de signature `app/xeq-release.jks`, à remplacer par votre propre clé pour une publication).

minSdk **31** (`DynamicsProcessing` est API 29, mais les listeners de contrôle et le tile
Quick Settings demandent 31), targetSdk **35** (Android 15). `gradle.properties` contient
`android.suppressUnsupportedCompileSdk=35` parce qu'AGP 8.5.2 ne connaît pas encore API 35.

## Arborescence

```
app/src/main/java/com/xeq/app/
  XeqApp.kt                 application, store partagé
  MainActivity.kt           UI Compose
  model/Models.kt           Preset, OutputBinding, AppState, bandes
  data/Store.kt             persistance JSON
  audio/AudioEngine.kt      DynamicsProcessing sur session 0, mapping des bandes
  audio/BandMapper.kt       courbe 10 points -> bandes réelles du device
  audio/DeviceMonitor.kt    routage + noms Bluetooth + application des bindings
  service/XeqService.kt     foreground service (effet maintenu vivant)
  tile/XeqTile.kt           Quick Settings tile
  ui/                       thème, écrans, graphiques
```

## Licence

Copyright (C) 2026 [crazytiti](https://github.com/crazytiti)

Le code de ce dépôt est publié sous **GNU General Public License v3.0** (voir
[`LICENSE`](LICENSE)). L'APK précompilé `Xeq.apk` est la même œuvre distribuée sous forme
d'objet, donc la même licence s'applique à l'APK.

`app/xeq-release.jks` est la clé de signature utilisée pour construire l'APK publié ici ; elle
est incluse pour que le dépôt reste reproductible, mais ce n'est pas une clé personnelle : pour
une publication sur un store, utilisez votre propre clé.

## Ce qui ne peut pas être vérifié depuis un PC

Le comportement dépend du HAL audio du téléphone. Sur l'appareil il faut vérifier :

- le nombre de bandes réellement allouées par l'effet et leurs fréquences ;
- si les fréquences demandées pour le bass boost sont acceptées (cf. `validateCutoffFrequency`
  dans AOSP : une bande refusée fait perdre le gain) ;
- si l'effet global (session 0) est exposé par le constructeur, ou si l'app bascule en mode
  app-scoped.
