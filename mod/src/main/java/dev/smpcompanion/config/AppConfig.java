package dev.smpcompanion.config;

import java.util.ArrayList;
import java.util.List;

/**
 * Modèle de la configuration partagée (fichier JSON {@code config/smpcompanion.json}).
 *
 * <p>Écrit par le launcher, lu (et rechargé à chaud) par le mod. Les valeurs par défaut ci-dessous
 * s'appliquent à tout champ absent du JSON : un fichier partiel reste donc valide.
 * Aucune clé API ici : voir {@code ai.apiKeyEnv} / {@code ai.apiKeyFile}.
 */
public final class AppConfig {

    public int version = 1;
    public Ai ai = new Ai();
    public Persona persona = new Persona();
    public Triggers triggers = new Triggers();
    public ChatPatterns chatPatterns = new ChatPatterns();
    public Memory memory = new Memory();
    public Radar radar = new Radar();
    public Nav nav = new Nav();

    public static final class Ai {
        public boolean enabled = true;
        /** "openai_compatible" (OpenAI, Ollama, LM Studio, OpenRouter...) ou "anthropic". */
        public String provider = "openai_compatible";
        public String baseUrl = "https://api.openai.com/v1";
        public String model = "gpt-4o-mini";
        /** Nom de la variable d'environnement qui contient la clé API (posée par le launcher). */
        public String apiKeyEnv = "SMP_AI_API_KEY";
        /** Alternative : chemin d'un fichier texte contenant uniquement la clé (hors du JSON). */
        public String apiKeyFile = "";
        public double temperature = 0.8;
        public int maxTokens = 200;
        /** Certains modèles OpenAI récents exigent "max_completion_tokens". */
        public String maxTokensField = "max_tokens";
        public int timeoutSeconds = 20;
    }

    public static final class Persona {
        public String botName = "IA";
        public String systemPrompt = "Tu es un joueur sympa d'un serveur Minecraft SMP entre amis. "
                + "Tu réponds de façon courte, naturelle et drôle, comme dans un chat de jeu.";
        public String tone = "décontracté, taquin mais bienveillant";
        public String language = "français";
        /** false : l'IA a pour consigne de ne jamais donner de coordonnées. */
        public boolean allowCoordinates = false;
        /** Préfixe visible devant chaque réponse : les autres joueurs savent que c'est une IA. */
        public boolean prefixReplies = true;
        public String replyPrefix = "[IA] ";
        public int maxReplyChars = 200;
        public List<String> extraRules = new ArrayList<>();
    }

    public static final class Triggers {
        public boolean privateMessage = true;
        public boolean publicChat = true;
        public List<String> mentions = new ArrayList<>(List.of("@ia"));
        /** Probabilité (0..1) de répondre à un message public sans mention. 0 = jamais. */
        public double randomReplyChance = 0.0;
        public int cooldownSecondsPerPlayer = 8;
        public int maxRepliesPerMinute = 6;
        public int reactionDelayMinMs = 1200;
        public int reactionDelayMaxMs = 3500;
        /** Vide = tout le monde. Sinon, seuls ces joueurs peuvent déclencher l'IA. */
        public List<String> allowedPlayers = new ArrayList<>();
        public List<String> ignoredPlayers = new ArrayList<>();
    }

    public static final class ChatPatterns {
        /** Journalise chaque ligne de chat brute (pour ajuster les regex à ton serveur). */
        public boolean logRawMessages = false;
        /** Commande d'envoi d'un MP, sans le "/" initial. Variables : {player} {text}. */
        public String sendPrivateCommand = "msg {player} {text}";
        /** Regex avec groupes nommés (?&lt;sender&gt;...) et (?&lt;message&gt;...). */
        public List<String> privateIncoming = new ArrayList<>();
        public List<String> publicChat = new ArrayList<>();
        /** Lignes à ignorer d'office (écho de nos propres /msg envoyés...). */
        public List<String> ignore = new ArrayList<>();
    }

    public static final class Memory {
        public boolean enabled = true;
        public int maxMessages = 20;
    }

    public static final class Radar {
        public boolean enabled = true;
        public boolean startVisible = true;
        /** "fair_play" : joueurs actuellement visibles uniquement. "full" : + dernières positions connues. */
        public String mode = "fair_play";
        public double alertRadius = 48.0;
        public int maxEntries = 5;
        public boolean joinLeaveNotifications = true;
        public boolean proximityAlerts = true;
        /** Effectif uniquement en mode "full". */
        public boolean showLastKnown = false;
        /** Effectif uniquement en mode "full". */
        public boolean showCoordinates = false;
        public int hudX = 6;
        public int hudY = 6;

        public boolean isFull() {
            return "full".equalsIgnoreCase(mode);
        }
    }

    /**
     * Assistant de déplacement : va jusqu'à des coordonnées ou rejoint un ami, en simulant des touches
     * (marche, sprint, saut). Ne casse, ne pose et ne modifie rien ; l'utilisateur reprend la main à la
     * moindre touche de déplacement.
     */
    public static final class Nav {
        public boolean enabled = true;
        /** Chute volontaire maximale. 3 = jamais de dégâts de chute. */
        public int maxFallBlocks = 3;
        public boolean allowSwim = true;
        /** Durée maximale cumulée d'une recherche de chemin (ms). */
        public int maxSearchMs = 1500;
        public boolean sprint = true;
        /** Vitesse de rotation max de la caméra, en degrés par tick (rotation « humaine » plutôt que sèche). */
        public double turnSpeedDegPerTick = 25.0;
        /** Rejoindre un joueur : en fair_play, seulement s'il est déjà chargé/visible côté client. */
        public double followDistance = 3.0;
    }
}
