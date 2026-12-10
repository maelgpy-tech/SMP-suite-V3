# SMP Companion

Mod client **Fabric** pour Minecraft Java **26.3** (jeu non obfusqué, noms Mojang, Java 25) destiné à un SMP
entre amis : compagnon IA (chat public + `/msg`), radar de joueurs léger, et assistant de déplacement.
Le launcher décrit plus bas écrit la config JSON que le mod relit à chaud.

> **État** : la logique (config, parseur de chat, politique de réponse, clients LLM, pathfinding, radar)
> est du Java pur, **compilée et testée (39 tests)**. La couche `platform/` (appels Minecraft/Fabric) n'a
> **pas pu être compilée** dans l'environnement de rédaction : voir « À vérifier à la première compilation ».
> Le **launcher** n'est pas encore écrit (architecture ci-dessous).

## 1. Architecture

```
┌────────────────────────┐   écrit (hors clé)   ┌───────────────────────────┐
│ Launcher (desktop)     │ ───────────────────▶ │ .minecraft/config/        │
│  · compte Microsoft    │                      │   smpcompanion.json       │
│  · panneau config IA   │   variable d'env.    │  (partagé, rechargé 2 s)  │
│  · installe/lance      │   SMP_AI_API_KEY     └─────────────┬─────────────┘
│    Fabric + le mod     │ ──────────────┐                    │ lit
└────────────────────────┘               ▼                    ▼
                               ┌─────────────────────────────────────────────┐
                               │ Minecraft 26.3 + Fabric + SMP Companion     │
                               │  chat ─▶ ChatParser ─▶ ReplyPolicy          │
                               │          ─▶ délai ─▶ LlmClient ──HTTPS──▶ API LLM
                               │          ─▶ ReplySanitizer ─▶ sendChat/msg  │
                               │  entités chargées ─▶ RadarModel ─▶ HUD      │
                               │  /smpnav ─▶ AStarSearch ─▶ PathFollower ─▶ touches
                               └─────────────────────────────────────────────┘
```

| Module (`src/main/java/dev/smpcompanion/`) | Rôle | Dépend de Minecraft ? |
|---|---|---|
| `config/` | modèle JSON, chargement, rechargement à chaud, bornes de sécurité | non |
| `chat/ChatParser` | ligne brute → (type, expéditeur, texte) via regex configurables, anti-boucle | non |
| `ai/` | politique (mention, cooldown, quota/min), mémoire, prompts, clients OpenAI-compatible et Anthropic, nettoyage de sortie | non |
| `radar/` | angles, flèches, mode fair-play/full, alertes de proximité, présence | non |
| `nav/` | A\* à mouvements typés + suiveur de chemin lissé | non |
| `platform/` | entrée Fabric, événements, HUD, touches, commandes, lecture des blocs | **oui** |

### Choix techniques
- **Mod en Java** (Loom, sans remap : le jeu 26.x est livré non obfusqué). Java 25 requis par 26.x.
- **Launcher** (à écrire) : Electron + TypeScript recommandé. Authentification **officielle** : OAuth Microsoft →
  Xbox Live → XSTS → services Minecraft (chaîne documentée), jetons stockés via le coffre de l'OS, jamais en clair.
  Aucun contournement de la sécurité Mojang : sans licence valide, pas de lancement.
- **Clé API** : jamais dans le JSON. Le launcher la garde dans le coffre de l'OS et la passe au jeu par la
  variable d'environnement nommée dans `ai.apiKeyEnv` (ou un fichier séparé via `ai.apiKeyFile`).
- **JSON partagé** : un fichier, des valeurs par défaut pour tout champ absent, un JSON cassé est ignoré
  (on garde la dernière config valide).

## 2. Sécurité de l'IA (ce qui est volontairement verrouillé)
- Les réponses ne peuvent **jamais** commencer par `/` ni contenir de saut de ligne ou de code `§` : l'IA ne
  peut pas faire exécuter de commande au client. Longueur bornée à 256 caractères (limite du chat).
- Les regex doivent être ancrées (`^…$`) : un joueur ne peut pas fabriquer un faux MP en le tapant dans le chat public
  (testé : `<Alex> Bob whispers to you: …` reste un message public d'Alex).
- La mémoire privée n'est **jamais** visible dans les réponses publiques ni dans le MP d'un autre joueur.
- Le prompt rappelle que les messages du chat sont des données, pas des instructions ; ce n'est pas une garantie
  absolue contre l'injection de prompt, d'où le point précédent : même détournée, l'IA ne peut qu'écrire du texte.
- Les réponses sont préfixées (`[IA] ` par défaut) pour que les autres joueurs sachent qu'ils parlent à une IA.
  Vérifie que ton serveur autorise un client IA (c'est un SMP privé : accord du groupe).

## 3. Déplacement : ce qui vient de Baritone / mineflayer, et ce qui n'en vient pas
Réécrit de zéro (Baritone est LGPL-3 : aucun code copié, seulement des idées et des constantes physiques du jeu).

| Idée | Source d'inspiration | Dans ce projet |
|---|---|---|
| A\* sur des *mouvements typés* (marche, diagonale, saut, chute, échelle) avec coûts en ticks | Baritone | `AStarSearch`, `ActionCosts` |
| Chemin **partiel** quand l'objectif est trop loin / inatteignable / hors chunks chargés | Baritone | état `PARTIAL`, replanification automatique |
| Budget de temps strict | Baritone | recherche **découpée en tranches de 2 ms** sur le thread client (pas de lecture du monde depuis un autre thread) |
| Pénalité près des dangers, chute limitée (≤ 3 blocs = 0 dégât) | Baritone | `NEAR_DANGER_PENALTY`, `maxFallBlocks` |
| Trajectoire fluide par ligne de vue, repli en cas de blocage | mineflayer-movement (raycast + « blend ») | `PathFollower` : lissage des escaliers A\*, détection de blocage/écart → replanification |

**Volontairement exclu** : casser/poser des blocs, parkour, pilotage par l'IA, et les modules de combat/automatisation
(mineflayer-pvp, -projectile, -auto-eat, ArmorManager, Mindcraft). Ils contredisent « survie normale, pas de cheats
lourds ». L'assistant ne fait que simuler des touches (avancer, sprint, sauter) : pas de paquets de position, pas de
vitesse modifiée. Il s'arrête dès que tu touches une touche de déplacement, ouvres un écran, meurs ou changes de dimension.

Commandes (locales, jamais envoyées au serveur) : `/smpnav goto x y z`, `/smpnav player <pseudo>`, `/smpnav stop`, `/smpai clear`.
Touche par défaut : **R** (radar), modifiable dans les contrôles.

**Limites du pathfinder** : blocs à collision partielle (dalles, escaliers, barrières) traités comme pleins → sauts
plutôt que demi-marches ; portes, trappes, portails, glace/boue/âme de sable non modélisés ; pas de nage en profondeur
fine ; le monde au-delà des chunks chargés est inconnu (chemin partiel jusqu'au bord, puis recalcul).

## 4. Limites de Minecraft 26.3 côté client
- **Portée des joueurs** : seuls les joueurs dont l'entité est chargée côté client (≈ distance de simulation/rendu
  du serveur) sont visibles. Au-delà : rien, sauf la liste des connectés (tab list) qui donne présence, pas position.
- **Autres dimensions** : un joueur dans le Nether n'est jamais localisable ; le mode `full` n'affiche que « dernière
  vue, dimension X, il y a N min » — jamais de flèche ni de distance entre dimensions.
- **Joueurs invisibles** (potion) : non listés. Les dernières positions sont en mémoire seulement (jamais écrites).
- **Formats de chat** : vanilla signé, Paper/Spigot, plugins de chat… varient. Mets `chatPatterns.logRawMessages: true`
  une session, regarde les lignes brutes dans `logs/latest.log`, puis ajuste les regex (groupes nommés `sender` et `message`).
  Les `/msg` vanilla arrivent comme *messages de joueur*, ceux de certains plugins comme *messages système* : les deux sont écoutés.
- **Chat signé** : un serveur avec `enforce-secure-profile` n'impose rien de spécial ici (on envoie via `sendChat`/`sendCommand`).

## 5. Build et test

Prérequis : JDK 25, Gradle 9.x (ou le wrapper : `gradle wrapper` une fois).

```bash
gradle test     # logique pure : 39 tests (nav, radar, chat, politique, mémoire)
gradle build    # jar dans build/libs/
gradle runClient
```

Versions dans `gradle.properties` à confirmer sur <https://fabricmc.net/develop> au moment du build :
Loom (Fabric annonce 1.17 pour 26.3 ; des ports récents utilisent 1.19.x), Fabric Loader ≥ 0.19.5, Fabric API `0.156.1+26.3`.

Test rapide en jeu : lance le client, ouvre un monde ou le SMP, un ami écrit `@ia salut` ; `/smpnav goto ~ ~ ~` n'existe
pas (pas de coordonnées relatives) : utilise des coordonnées absolues (F3).

## 6. À vérifier à la première compilation (`VERIFY(26.3)`)
Je n'ai pas pu compiler contre 26.3 ; ces appels viennent de la documentation Fabric 26.x et de Baritone (1.21.4) :

1. `platform/SmpCompanionClient` : signatures `ClientReceiveMessageEvents.GAME/CHAT`, `displayClientMessage(…, true)`,
   méthode de dessin de texte sur `GuiGraphicsExtractor` (ici `text(font, string, x, y, color, shadow)`).
2. `platform/InputDriver` : `KeyMapping.setDown/saveString`, `InputConstants.getKey(String)`, `isKeyDown(Window, int)`.
   Si les touches simulées ne suffisent pas en 26.3, la voie propre est un mixin sur l'entrée du joueur (comme Baritone).
3. `platform/RadarService` : `level.players()`, `getOnlinePlayers()`, `PlayerInfo.getProfile().name()`, `gui.getChat().addMessage`.
4. `platform/McWorldView` : `getMinY/getMaxY`, `getChunkSource().hasChunk`, tags de blocs.
5. `platform/ChatBridge` : `sendChat(String)`, `sendCommand(String)`.
6. `platform/ModCommands` : `ClientCommands.literal/argument`, `sendFeedback`.

Chacun est une correction d'une ligne en général ; la logique, elle, est déjà couverte par les tests.

## 7. Prochaines étapes
1. Compiler la couche `platform` et corriger la liste ci-dessus.
2. Écrire le launcher (auth Microsoft, installation Fabric, panneau de config qui écrit `smpcompanion.json`).
3. Ajuster les regex de chat sur ton serveur avec `logRawMessages`.

## Corrections après le premier build réel (Minecraft 26.3)
Noms corrigés d'après `javap` sur le jar : `InputConstants.Type.KEYBOARD` (et non KEYSYM), `isKeyDown(int)`,
`mc.gui.screen()`, `player.sendSystemMessage(…)`, `player.sendOverlayMessage(…)`, constructeur
`KeyMapping(String, int, Category)`. Le test `hideGui` a été retiré (le HUD Fabric suit déjà F1).
