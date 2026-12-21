package com.joeysretro.joey64.game

/** One environment write; [value] null unsets. */
data class EnvWrite(val key: String, val value: String?)

/**
 * Where env writes land (item 9 section 5): Android's Os.setenv/unsetenv,
 * Linux item 1's JNI shim. Writes are refused after the host starts:
 * glibc setenv is not safe beside a getenv on another thread, and the
 * host's own threads exist from start() on. Mid-game changes go through
 * the host's dev env table (NativeBridge.setDevEnv), never here.
 */
interface EnvSink {
    fun set(key: String, value: String)
    fun unset(key: String)
    fun get(key: String): String?
}

/**
 * The session's environment: an ordered plan of writes in two phases, and
 * [view], what was written, so shared code asks it instead of the process
 * env (the JVM's System.getenv is a start-of-process snapshot and would
 * miss Linux's writes).
 *
 * Phase 1 (before loadCore; on Linux before SDL video init and before
 * HostLibrary.load) and phase 2 (before loadGame) mirror MainActivity's
 * onCreate and launchGame writes and their precedence: dev env wins,
 * already-set wins over settings, netplay keys are cleared for a game
 * without a room.
 */
class GameEnv(private val sink: EnvSink, private val log: (String) -> Unit = {}) {
    private val written = LinkedHashMap<String, String?>()
    private var started = false

    /** What the session last wrote for [key], else what the process already had. */
    fun view(key: String): String? = if (key in written) written[key] else sink.get(key)

    fun roomPlay(): Boolean = view("N64_NETPLAY") != null || view("N64_NETPLAY_SERVE") != null

    /** The host started: no env write is allowed from here on. */
    fun markStarted() { started = true }

    fun apply(plan: List<EnvWrite>): Boolean {
        if (started) {
            log("env: refused ${plan.size} write(s) after start: ${plan.map { it.key }}")
            return false
        }
        for (w in plan) {
            if (w.value == null) sink.unset(w.key) else sink.set(w.key, w.value)
            written[w.key] = w.value
        }
        return true
    }

    companion object {
        /** Cleared at every start so one room never makes the next game a room (MainActivity NETPLAY_ENV). */
        val NETPLAY_ENV = listOf(
            "N64_NETPLAY", "N64_NETPLAY_SERVE", "N64_NETPLAY_NAME",
            "N64_NETPLAY_KEYS", "N64_NETPLAY_KEY", "N64_NETPLAY_RB_CAP",
        )

        /** Parse a dev `--es env "K=V,K2=V2"` string; malformed pairs are skipped, as MainActivity skips them. */
        fun parseDevEnv(devEnv: String?): List<EnvWrite> =
            devEnv?.split(',')?.mapNotNull { kv ->
                val parts = kv.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                EnvWrite(parts[0].trim(), parts[1].trim())
            } ?: emptyList()

        fun devSets(devEnv: String?, key: String): Boolean = devEnv?.contains("$key=") == true

        /**
         * Phase 1, in MainActivity's order: clear the netplay keys, set the
         * room's from the launch (trusted only — an untrusted launch has
         * none), clear the last start's settings keys, dev env, then the
         * settings env where nothing is already set (dev and pre-set win).
         * [alreadySet] reads the process env as it stands before the plan.
         * GPU switches that are env are applied by the shell through
         * [gpuPlan] at the same points MainActivity calls applyGpuSettings.
         */
        fun phase1(
            launch: GameLaunch,
            lastSettingsKeys: Collection<String>,
            settingsEnv: Map<String, String>,
            // Item 12 section 3: rooms only where the bundled core has them.
            // A launch carrying netplay args on a stock core starts alone.
            netplayRooms: Boolean = true,
            log: (String) -> Unit = {},
            alreadySet: (String) -> Boolean = { false },
        ): List<EnvWrite> {
            val plan = ArrayList<EnvWrite>()
            for (k in NETPLAY_ENV) plan += EnvWrite(k, null)
            val wantsRoom = launch.netplayHost != null || launch.netplayJoin != null
            if (wantsRoom && !netplayRooms) log("this core has no netplay rooms")
            if (launch.trusted && netplayRooms) {
                launch.netplayHost?.let { plan += EnvWrite("N64_NETPLAY_SERVE", it) }
                launch.netplayJoin?.let { plan += EnvWrite("N64_NETPLAY", it) }
                launch.netplayName?.let { plan += EnvWrite("N64_NETPLAY_NAME", it) }
                launch.netplayKeys?.let { plan += EnvWrite("N64_NETPLAY_KEYS", it) }
                launch.netplayKey?.let { plan += EnvWrite("N64_NETPLAY_KEY", it) }
            }
            for (k in lastSettingsKeys) plan += EnvWrite(k, null)
            val dev = parseDevEnv(launch.dev?.env)
            plan += dev
            val setByPlan = plan.filter { it.value != null }.map { it.key }.toSet()
            val cleared = plan.filter { it.value == null }.map { it.key }.toSet()
            for ((k, v) in settingsEnv) {
                if (k in setByPlan) continue
                if (k !in cleared && alreadySet(k)) continue
                plan += EnvWrite(k, v)
            }
            return plan
        }

        /** The keys of [plan] a later start must clear (MainActivity's settingsEnvKeys). */
        fun settingsKeysOf(plan: List<EnvWrite>, settingsEnv: Map<String, String>): List<String> =
            plan.filter { it.value != null && it.key in settingsEnv }.map { it.key }

        /** GPU switches as env (MainActivity applyGpuSettings): only keys not already set. */
        fun gpuPlan(settings: List<Pair<String, String>>, alreadySet: (String) -> Boolean): List<EnvWrite> =
            settings.filter { !alreadySet(it.first) }.map { EnvWrite(it.first, it.second) }

        /**
         * Phase 2, before loadGame (MainActivity launchGame). Each value is
         * what the shell computed; null unsets, as launchGame unsets for a
         * game the value does not apply to. A key the dev env sets is left
         * alone entirely ("--es env wins").
         */
        fun phase2(devEnv: String?, values: Phase2): List<EnvWrite> {
            val plan = ArrayList<EnvWrite>()
            fun put(key: String, value: String?) {
                if (!devSets(devEnv, key)) plan += EnvWrite(key, value)
            }
            put("N64_GAME_CODE", values.gameCode)
            put("N64_DRC_LIST", values.drcList)
            put("N64_MOUSE", if (values.mouse) "1" else null)
            put("XDG_CACHE_HOME", values.cacheHome)
            put("N64_VRU_MODEL", values.vruModel)
            values.netplayGateway?.let { put("N64_NETPLAY_GW", it) }
            if (values.room) put("N64_NETPLAY_RB_CAP", values.rollbackCap?.toString())
            put("N64_STATE_RING", values.stateRingDir)
            if (!devSets(devEnv, "N64_RDP_TEXPACK")) {
                plan += EnvWrite("N64_RDP_TEXPACK", values.texPackDir)
                if (!devSets(devEnv, "N64_RDP_TEXPACK_WARM")) plan += EnvWrite("N64_RDP_TEXPACK_WARM", values.texPackWarm)
                values.texPackMb?.let { plan += EnvWrite("N64_RDP_TEXPACK_MB", it.toString()) }
            }
            return plan
        }
    }

    data class Phase2(
        val gameCode: String? = null,
        val drcList: String? = null,
        val mouse: Boolean = false,
        val cacheHome: String? = null,
        val vruModel: String? = null,
        val netplayGateway: String? = null,
        val room: Boolean = false,
        val rollbackCap: Int? = null,
        val stateRingDir: String? = null,
        val texPackDir: String? = null,
        val texPackWarm: String? = null,
        val texPackMb: Int? = null,
    )
}
