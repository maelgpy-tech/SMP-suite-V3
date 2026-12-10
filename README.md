# SMP Suite — launcher (.exe) + mod Fabric

```
suite/
├─ launcher/   Launcher Electron : compte Microsoft, installation Minecraft 26.3 + Fabric + Fabric API + mod,
│              panneau de réglages IA / chat / radar / déplacement  →  SMP-Launcher-x.y.z.exe (portable)
├─ mod/        Mod Fabric « SMP Companion » (IA, radar, assistant de déplacement) — voir mod/README.md
├─ .github/workflows/build.yml   construit le .exe sur un serveur Windows (pas besoin d'installer quoi que ce soit)
└─ build.bat   construit le .exe en local sous Windows
```

## État honnête

| Partie | État |
|---|---|
| Logique du launcher (auth, installation, ligne de commande, config, secrets) | écrite, **31 tests passent** (Node, faux réseau) |
| Fenêtre Electron (main / preload / interface) | écrite, syntaxe et câblage vérifiés, **jamais lancée** (Electron indisponible dans mon environnement) |
| Mod Fabric : logique pure | **39 tests passent** |
| Mod Fabric : couche Minecraft (`platform/`) | **non compilée** — 9 points `VERIFY(26.3)` à corriger au premier build |
| Le `.exe` | **pas encore construit** : je n'ai ni Windows ni accès au registre npm ici. Il se construit en une action, voir ci-dessous |
| Téléchargement/lancement réel de Minecraft 26.3 | **non essayé** (hors réseau). Le format des JSON Mojang est géré, mais 26.3 peut réserver des surprises |

Le premier lancement réel est donc un test : attends-toi à corriger quelques détails. Le journal intégré affiche la
commande Java (jeton masqué) et la sortie du jeu pour diagnostiquer vite.

## Obtenir le .exe (le plus simple : GitHub Actions)

1. Crée un dépôt GitHub **privé** et envoie-y le contenu de ce dossier.
2. Onglet **Actions** → « Build SMP Launcher (.exe) » → *Run workflow* (ou simplement pousse un commit).
3. Quand c'est vert, ouvre l'exécution → **Artifacts** → `SMP-Launcher-exe` → télécharge `SMP-Launcher-0.1.0.exe`.

Le workflow construit d'abord le mod, l'embarque dans le launcher, lance les tests, puis produit le `.exe`.
Si le mod ne compile pas encore (voir ci-dessus), le `.exe` est quand même produit, sans le mod, et le launcher te le signale.

**En local (Windows)** : installe Node 22, JDK 25 et Gradle 9, puis double-clique `build.bat` → `launcher\dist\SMP-Launcher-0.1.0.exe`.

Le `.exe` n'est pas signé : Windows SmartScreen affichera « Windows a protégé votre ordinateur » →
*Informations complémentaires* → *Exécuter quand même*. (Une signature de code est payante.)

## Avant la première connexion : ton application Azure (gratuit, 5 min)

La connexion Microsoft **officielle** exige un identifiant d'application (*client ID*) qui t'appartient — je ne peux
pas en fournir un, et il ne faut pas réutiliser celui d'un autre launcher.

1. <https://portal.azure.com> → **Inscriptions d'applications** → **Nouvelle inscription**.
2. Types de comptes : *Comptes Microsoft personnels uniquement* (ou « tout annuaire + comptes personnels »). Pas d'URI de redirection.
3. **Authentification** → *Paramètres avancés* → **Autoriser les flux clients publics : Oui**. Enregistre.
4. Copie l'**ID d'application (client)** dans le launcher : *Avancé → Identifiant d'application Azure*.
5. À ma connaissance, Mojang demande que les **nouvelles** applications soient approuvées (formulaire dédié) avant
   d'accéder à l'API des services Minecraft ; sans cela, l'étape Minecraft peut répondre 403. Cherche « Minecraft Java
   Edition Microsoft app approval form » pour la démarche à jour — c'est la seule étape qui n'est pas immédiate.

## Utilisation

1. **Avancé** : colle le client ID ; **Détecter** vérifie Java (≥ 25 pour Minecraft 26.x : installe Eclipse Temurin si besoin).
2. **Jouer** → *Se connecter* : un code s'affiche, une page Microsoft s'ouvre, tu valides.
3. **IA** : préréglage OpenAI / Anthropic / Ollama, modèle, clé API. **Enregistrer**.
4. **Jouer** : indique l'adresse du SMP (connexion directe) puis *Jouer*. Première fois : téléchargement (quelques minutes).
5. En jeu : `@ia salut` dans le chat, `R` pour le radar, `/smpnav player ami`. La config se recharge à chaud.

## Sécurité

- **Compte** : chaîne officielle Microsoft → Xbox → XSTS → Minecraft (code d'appareil). Sans licence, pas de jeu. Aucun contournement.
- **Secrets** (clé API, jeton de rafraîchissement) : chiffrés par Windows (DPAPI via Electron `safeStorage`), jamais écrits en clair,
  jamais renvoyés à l'interface. La clé API est passée au jeu par variable d'environnement, **jamais** dans `smpcompanion.json`.
- **Interface** : isolation de contexte + sandbox, CSP stricte, aucun accès Node depuis la page, canaux IPC listés, navigation bloquée,
  ouverture externe limitée aux domaines Microsoft.
- **Téléchargements** : URLs officielles uniquement (Mojang, Fabric, Modrinth), sha1 vérifié, écriture atomique, chemins confinés
  au dossier du jeu (refus des `../`, y compris dans les archives).
- **Données** : tout vit dans `%APPDATA%\SMPLauncher\` (jeu, instance, `config\smpcompanion.json`) ; réglages dans le dossier utilisateur d'Electron.

## Limites connues
- Pas de runtime Java embarqué : le launcher en cherche un (réglage, launcher officiel, `JAVA_HOME`, PATH).
- Windows x64 uniquement (la logique est portable, la cible de build ne l'est pas).
- Un seul profil/instance, une seule version de Minecraft à la fois (réglable dans Avancé).
- Pas de mise à jour automatique du launcher lui-même.
