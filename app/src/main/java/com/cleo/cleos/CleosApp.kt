package com.cleo.cleos

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import androidx.room.Room
import androidx.room.withTransaction
import com.cleo.cleos.ai.AiSelfAvatar
import com.cleo.cleos.ai.Calls
import com.cleo.cleos.ai.ChatClient
import com.cleo.cleos.ai.ChatRepository
import com.cleo.cleos.ai.EarVoice
import com.cleo.cleos.ai.Glance
import com.cleo.cleos.ai.Later
import com.cleo.cleos.ai.Letters
import com.cleo.cleos.ai.Listening
import com.cleo.cleos.ai.Lyrics
import com.cleo.cleos.ai.PhoneCalendar
import com.cleo.cleos.ai.PhoneClock
import com.cleo.cleos.ai.PhoneLocation
import com.cleo.cleos.ai.PhoneMusic
import com.cleo.cleos.ai.McpClient
import com.cleo.cleos.ai.McpHub
import com.cleo.cleos.ai.Recaps
import com.cleo.cleos.ai.OpenMeteo
import com.cleo.cleos.ai.SecretRequests
import com.cleo.cleos.ai.Speaker
import com.cleo.cleos.ai.ToolBox
import com.cleo.cleos.ai.Transcriber
import com.cleo.cleos.data.BackupService
import com.cleo.cleos.data.Companions
import com.cleo.cleos.data.ForeignImport
import com.cleo.cleos.data.ImageStore
import com.cleo.cleos.data.McpServers
import com.cleo.cleos.data.SecretStore
import com.cleo.cleos.data.SettingsRepository
import com.cleo.cleos.data.Stickers
import com.cleo.cleos.data.db.AppDatabase
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class CleosApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Before anything that could fail: a crash while the rest is set up is kept too.
        CrashLog.install(this)
        container = AppContainer(this)
        // Up first, while the app is in front: this is the one moment the phone lets a foreground
        // service start, and leaving it is the moment it doesn't (AppContainer, ReplyKeeper).
        KeepAliveService.start(this)
        // Nothing below is needed for the first frame, and each of them touches the database or
        // WorkManager: done here they hold the window back, so they go out once it is up.
        container.appScope.launch { container.notifier.channels() }
        // Keep the island toggle in sync so ongoing call / reply notifications can be promoted.
        container.appScope.launch {
            container.settings.settings.collect {
                container.notifier.islandEnabled = it.islandEnabled
                container.notifier.replyIslandEnabled = it.replyIslandEnabled
            }
        }
    }
}

/** Where a tapped notification leads: MainActivity reads it from the intent, the screens follow. */
sealed interface Opening {
    data class Chat(val conversationId: Long) : Opening

    data class Diary(val id: Long) : Opening
    data class Letter(val id: Long) : Opening
    data class Focus(val taskId: Long? = null) : Opening
}

/** Hand-made dependency wiring; the app is small enough not to need a DI framework. */
class AppContainer(context: Context) {
    /**
     * Outlives any screen: saves and replies started here finish even if the user leaves.
     *
     * Nothing out here may take the app down with it. Without a handler of its own, an exception
     * from any of these jobs goes to the thread's own and closes the app — which is how the rarest
     * thing in this file became the loudest: a wake that outlived its TA failed on the row it was
     * writing and killed the process. A background job that fails now is written down instead
     * (CrashLog.note, shown in 关于), and only that job is let go of.
     */
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> CrashLog.note(context, error) },
    )

    val db: AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, "cleos.db")
        .addMigrations(AppDatabase.MIGRATION_73_74, AppDatabase.MIGRATION_74_75, AppDatabase.MIGRATION_75_76, AppDatabase.MIGRATION_76_77, AppDatabase.MIGRATION_77_78, AppDatabase.MIGRATION_78_79, AppDatabase.MIGRATION_79_80)
        .build()
    val focus = com.cleo.cleos.focus.FocusRepository(context, db)
    val settings = SettingsRepository(context)
    val secrets = SecretStore(context)
    val httpPermissions = com.cleo.cleos.data.HttpPermissions(secrets)
    val modelProfiles = com.cleo.cleos.data.ModelProfiles(secrets)
    val images = ImageStore(context)
    /** The sound of calls, in the app's own files (see Calls). */
    val callRecordings = com.cleo.cleos.data.CallRecordings(context, db)
    val feed = com.cleo.cleos.data.FeedRepository(db, images)

    private val http = com.cleo.cleos.network.EndpointTransport.clientBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        // Reasoning models can think for a long time before the first visible token.
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    internal val updates = Updates(context, http, version)

    val companions = Companions(db, settings, secrets, images, callRecordings)
    val toolDiagnostics = com.cleo.cleos.diagnostics.ToolDiagnostics(context)
    val chatClient = ChatClient(http, diagnostic = { toolDiagnostics.record(it) }, prepare = { request, url ->
        com.cleo.cleos.network.EndpointTransport.prepare(request, url, httpPermissions.allowed(url))
    }, customHeader = { settings.current().let { it.customHeaderName to it.customHeaderValue } },
        // Replies are given room of their own: a relay that states no limit picks one, and a
        // small pick cuts a sentence in half (see OutputLimit).
        replyRoom = { com.cleo.cleos.ai.OutputLimit.initial(settings.current().contextWindow) })
    val focusCompanion by lazy { com.cleo.cleos.focus.FocusCompanion(db, secrets::key, secrets::revision,
        com.cleo.cleos.ai.FocusCompanionReader(chatClient), appScope) }
    val feedNews = com.cleo.cleos.ai.FeedNews(http.newBuilder().callTimeout(18, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build())
    val photoSource = com.cleo.cleos.ai.PhotoLibraries(
        com.cleo.cleos.ai.OpenversePhotos(http, version) { toolDiagnostics.record(it) },
        com.cleo.cleos.ai.WordPressPhotos(http, version) { toolDiagnostics.record(it) },
    ) { settings.current().photoLibrary }
    val feedAi = com.cleo.cleos.ai.FeedAi(db, settings, secrets, chatClient, feedNews, feed, images, photoSource)
    private val calendar = PhoneCalendar(context)
    /** The TA's pictures. Asked from here so that it has the TA's own service and key. */
    val photoMaker = com.cleo.cleos.ai.PhotoMaker(http, secrets, images, prepare = { request, url, allowHttp ->
        com.cleo.cleos.network.EndpointTransport.prepare(request, url, allowHttp)
    }, allowHttp = { httpPermissions.allowed(it) }, ta = { id ->
        db.companions().get(id)?.let { ta -> com.cleo.cleos.ai.ApiEndpoint(ta.apiBaseUrl, secrets.key(ta.apiBaseUrl).orEmpty(), ta.apiModel) }
    }, diagnostic = { toolDiagnostics.record(it) })

    /** What the phone is playing, and its words: the chat's 一起听 bar, a reply's line about it, music_control. */
    val music = PhoneMusic(context)
    val lyrics = Lyrics(http, "Cleos/$version (${Releases.url(Releases.HOSTS.first())})", appScope)
    // Typed: its note_for_later reaches [later], which is made further down from what uses this.
    val tools: ToolBox = ToolBox(
        db.todos(),
        db.diary(),
        OpenMeteo(http),
        requests = { id -> db.messages().requestsBy(id).mapNotNull { SecretRequests.decode(it.content) } },
        avatar = AiSelfAvatar(db, images, companions),
        letters = { id -> db.letters().allFor(id) },
        lore = db.lore(),
        location = PhoneLocation(context, http),
        later = { later },
        alarms = PhoneClock(context) { visible },
        calendar = calendar,
        music = music,
        patBack = { id, suffix -> chat.patBack(id, suffix) },
        reactBack = { conversation, message, emoji, remove -> chat.reactBack(conversation, message, emoji, remove) },
        planVisit = { conversation, minutes -> freeTopics.propose(conversation, minutes) },
        feed = com.cleo.cleos.ai.FeedBook(db.feed()) { id -> db.companions().get(id)?.name },
        feedActions = com.cleo.cleos.ai.FeedActions(db.feed(), { id -> db.companions().get(id) != null },
            { action -> db.withTransaction { action() } }),
        photos = com.cleo.cleos.ai.PhotoBook(photoSource, diagnostic = { toolDiagnostics.record(it) }),
        photoMaker = photoMaker,
        album = object : com.cleo.cleos.ai.AlbumSource {
            override suspend fun photos(companionId: Long): List<com.cleo.cleos.ai.AlbumPhoto> {
                // The TA is told which shelf a picture is on, so "那本相册里的" means something.
                val shelves = db.worldAlbum().albums(companionId).associate { it.id to it.name }.toMutableMap()
                // The default shelf is album 0 and has no row; its name is a setting, so a TA
                // that has been told about it says the same name the person sees.
                runCatching { settings.settings.first() }.getOrNull()?.albumNames?.get(companionId.toString())
                    ?.takeIf { it.isNotBlank() }?.let { shelves[0L] = it }
                return db.worldAlbum().photos(companionId).map {
                    com.cleo.cleos.ai.AlbumPhoto(it.id, it.file, it.caption, it.createdAt, shelves[it.albumId].orEmpty())
                }
            }
            override suspend fun add(companionId: Long, file: String, caption: String) {
                val createdAt = db.companions().get(companionId)?.createdAt ?: throw IllegalStateException("这位 TA 已经不在了")
                val picture = images.file(file)
                check(picture.isFile) { "照片已经不在手机里了" }
                worldAlbum.add(companionId, createdAt, worldAlbum.revision(), android.net.Uri.fromFile(picture), caption = caption)
            }
        },
        lastPicture = { conversation ->
            db.messages().lastPicture(conversation)?.let { row ->
                com.cleo.cleos.data.MessageImages.decode(row.images).lastOrNull()?.file
            }
        },
        requestCall = { conversation,ta,reason -> incomingCalls.request(conversation,ta,reason).id },
        phoneStatus = com.cleo.cleos.ai.GuardedPhoneStatus(com.cleo.cleos.ai.PhoneStatusReader(context)) { settings.current().tools },
        worldRecall = { args, ta, publicOnly -> db.withTransaction {
            if (com.cleo.cleos.ai.ToolGroup.WorldRecall !in settings.current().tools)
                throw com.cleo.cleos.ai.ToolFailure("回想世界已关闭，没有查询记录。", "设置里关着")
            com.cleo.cleos.ai.WorldRecall(db.world()).read(args, ta, publicOnly)
        } },
    )
    val recaps = Recaps(db, settings, secrets, chatClient, appScope)
    val mcp = McpHub(
        McpServers(secrets),
        McpClient(http, version, prepare = { request, server ->
            com.cleo.cleos.network.EndpointTransport.prepare(request, server.url, httpPermissions.allowed(server.url, server.id))
        }),
        diagnostic = { toolDiagnostics.record(it) },
        permitted = { server -> com.cleo.cleos.network.EndpointTransport.httpOrigin(server.url) == null || httpPermissions.allowed(server.url, server.id) },
    )
    /** The Serein memory library panel; talks to the memory server over the same MCP client. */
    val sereinPanel = com.cleo.cleos.data.SereinPanel(mcp, http, secrets,
        prepare = { request, server ->
            com.cleo.cleos.network.EndpointTransport.prepare(request, server.url, httpPermissions.allowed(server.url, server.id))
        })
    val transcriber = Transcriber(http, secrets)
    val translations by lazy { com.cleo.cleos.data.MessageTranslations(db, secrets::key, secrets::revision,
        com.cleo.cleos.ai.MessageTranslator(chatClient), appScope, privateBusy = { chat.busy(it) || chat.isTyping(it) },
        featureModel = { settings.current().translateModel }) }
    /** Translating what the TA thought; separate from the reply's own translation. */
    val thoughtTranslations by lazy { com.cleo.cleos.data.ThoughtTranslations(db, secrets::key,
        com.cleo.cleos.ai.MessageTranslator(chatClient), appScope,
        featureModel = { settings.current().translateModel }) }
    val speaker = Speaker(images, http, secrets)

    /** The TA's voice messages beside the ear, on headphones. */
    val ear = EarVoice(context, images)
    val wakeActivities = com.cleo.cleos.ai.WakeActivities(db) { com.cleo.cleos.ai.WakeRecovery.exits(context) }
    /** Light, factual interactions (read / transcript / playback / draft cleared): stored only, never a model request. */
    val interactions = com.cleo.cleos.ai.Interactions(db, appScope)
    val chat: ChatRepository = ChatRepository(
        db, settings, secrets, chatClient, tools, images, companions, recaps, mcp, transcriber, speaker, appScope,
        // A reply finished where the person isn't looking (they left, or went to another page): as a notification.
        replied = { ta, conversationId, said ->
            // Remember this one so the "正在回你" chip can finish as "N 条新消息" before it goes.
            notifier.noteFinished(ta, conversationId, said.size)
            if (!(visible && chatOnScreen == conversationId)) notifier.messages(ta, conversationId, said)
            if (said.none { it.letterId != null }) followUps.plan(ta, conversationId, said)
            freeTopics.replied(conversationId)
        },
        interrupted = { followUps.cancel(it); freeTopics.interrupt(it); feedVisits.interrupt(it); incomingCalls.cancelForConversation(it) },
        activities = wakeActivities,
        listening = { Listening(music, lyrics).line() },
    )
    val stickers = Stickers(context, db, images)
    val groupChat = com.cleo.cleos.ai.GroupChatRepository(db, settings, secrets, chatClient, images, appScope,
        groupTools = com.cleo.cleos.ai.GroupTools(tools) { settings.current() },
        diagnostic = { toolDiagnostics.record(it) }, transcribeVoice = transcriber::transcribe,
        synthesizeVoice = speaker::sound,
        storeVoice = { words, bytes, mime, prefix -> speaker.store(words, bytes, mime, prefix) }) { id ->
        db.conversations().idsFor(id).any { chat.busy(it) || chat.isTyping(it) }
    }
    val favorites = com.cleo.cleos.data.Favorites(db, settings, images)
    val backup = BackupService(context, db, settings, images, beforeReplace = { worldAlbumGallery.clear() })
    val imports = ForeignImport(context, db, companions)
    internal val deepSeekImports = com.cleo.cleos.data.DeepSeekImport(context, db, images)
    val notifier = Notifier(context, images)

    /** Phone calls with a TA. */
    val calls = Calls(context, db, chat, companions, settings, transcriber, speaker, appScope, callRecordings,
        diagnostic={toolDiagnostics.record(it)})
    val groupCalls = com.cleo.cleos.ai.GroupCalls(context, db, groupChat, chat, settings, secrets, transcriber, speaker, appScope,
        diagnostic = { toolDiagnostics.record(it) })
    val world: com.cleo.cleos.data.WorldLibrary by lazy {
        com.cleo.cleos.data.WorldLibrary(db, secrets, com.cleo.cleos.ai.WorldReader(chatClient, diagnostic = { toolDiagnostics.record(it) }), appScope, occupied = { id ->
            calls.state.value?.phase?.let { it != com.cleo.cleos.ai.CallPhase.Ended } == true ||
                groupCalls.state.value?.phase?.let { it != com.cleo.cleos.ai.CallPhase.Ended } == true ||
                groupChat.busyMember(id) || db.conversations().idsFor(id).any { chat.busy(it) || chat.isTyping(it) }
        }, diagnostic = { toolDiagnostics.record(it) },
            beforeArticleDelete = { ta, article -> worldPictures.beforeArticleDelete(ta, article) },
            beforeOutsideDelete = { ta, articles -> worldPictures.stopArticles(ta, articles) },
            discardFile = { companions.discardAvatar(it) }, picturePixels = { picture ->
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    if (images.validWorldPicture(images.file(picture.file), picture.width, picture.height, picture.sha256)) images.dataUrl(picture.file, 960) else null
                }
            }, galleryCandidates = { ta -> worldAlbumGallery.candidates(ta) },
            albumAutomaticAccess = { photo -> worldAlbumGallery.automaticAllowed(photo) }, albumPixels = { photo ->
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    if (images.validWorldPicture(images.file(photo.file), photo.width, photo.height, photo.sha256)) images.dataUrl(photo.file, 960) else null
                }
            })
    }
    val worldWritingScheduler by lazy {
        com.cleo.cleos.data.WorldWritingScheduler(context, db, secrets, world, appScope, diagnostic = { toolDiagnostics.record(it) })
    }
    val worldReading by lazy {
        com.cleo.cleos.data.WorldReadingScheduler(context, db, world, appScope, diagnostic = { toolDiagnostics.record(it) })
    }
    val worldOutside by lazy { com.cleo.cleos.data.WorldOutsideLibrary(db, com.cleo.cleos.data.WorldOutside(), appScope) }
    val worldPictures: com.cleo.cleos.data.WorldPictures by lazy { com.cleo.cleos.data.WorldPictures(db, images, appScope, discard = { companions.discardAvatar(it) }, beforeRemove = { ta, article -> world.stopPicture(ta, article) }) }
    val worldAlbum by lazy { com.cleo.cleos.data.WorldAlbum(db, images, beforeChange = { ta, photo -> world.stopAlbum(ta, photo) }, discard = { companions.discardAvatar(it) }) }
    val worldAlbumGallery by lazy { com.cleo.cleos.data.WorldAlbumGallery(context, db, worldAlbum, stop = { id -> world.stopAlbumBackground(id) }) }
    val worldPictureScheduler by lazy { com.cleo.cleos.data.WorldPictureScheduler(context, db, secrets, world, worldPictures, appScope, diagnostic = { toolDiagnostics.record(it) }) }
    val worldAlbumScheduler by lazy { com.cleo.cleos.data.WorldAlbumScheduler(context, db, secrets, world, appScope, diagnostic = { toolDiagnostics.record(it) }) }
    val worldOutsideScheduler by lazy {
        com.cleo.cleos.data.WorldOutsideScheduler(context, db, world, worldOutside, appScope, diagnostic = { toolDiagnostics.record(it) })
    }
    val worldTopicScheduler by lazy {
        com.cleo.cleos.data.WorldTopicScheduler(context, db, world, worldOutside, appScope, diagnostic = { toolDiagnostics.record(it) })
    }
    val incomingCalls = com.cleo.cleos.ai.IncomingCalls(context,db,settings,secrets,chat,notifier,appScope,
        visible={visible},start={ invitation ->
            settings.setCurrentCompanion(invitation.companionId)
            settings.setCurrentConversation(invitation.conversationId)
            opening.value=Opening.Chat(invitation.conversationId)
            if(visible) calls.startIncoming(invitation) else false
        },stopAccepted=calls::stopIncoming)

    /** Presentation only: audio outlives destinations and Activity recreation. A new session never matches this ID. */
    val minimizedGroupCall = MutableStateFlow<Long?>(null)
    /** The same for a call with one TA: set when it is made small, so the call page lets go of it. */
    val minimizedCall = MutableStateFlow<Long?>(null)
    fun showCall() {
        minimizedGroupCall.value = null
        minimizedCall.value = null
        if (groupCalls.state.value != null) toolDiagnostics.record("event=group_call_ui route=group_call result=show_requested")
    }
    fun minimizeGroupCall() {
        groupCalls.state.value?.takeIf { it.phase != com.cleo.cleos.ai.CallPhase.Ended }?.let {
            minimizedGroupCall.value = it.session
            toolDiagnostics.record("event=group_call_ui route=group_call result=minimize_requested")
        }
    }
    /** A call with one TA made small: its page closes, the round picture floats over other apps. */
    fun minimizeCall() {
        calls.state.value?.takeIf { it.phase != com.cleo.cleos.ai.CallPhase.Ended }?.let {
            minimizedCall.value = it.session
            toolDiagnostics.record("event=call_ui route=call result=minimize_requested")
        }
    }

    /** Whether the app is on screen (MainActivity, between onStart and onStop). */
    @Volatile
    var visible = false

    /**
     * The conversation whose chat is on screen right now (the chat tab showing, the app in front),
     * else null. Only what arrives there goes without a notification: the app being open is not
     * enough, since on another tab, or in settings, nothing new in the chat is seen.
     */
    @Volatile
    var chatOnScreen: Long? = null

    val later: Later = Later(
        context,
        db,
        chat,
        notifier,
        appScope,
        showing = { id -> visible && chatOnScreen == id },
        companions = companions,
        settings = settings,
        glance = Glance(db, calendar, settings) { PhoneCalendar.allowed(context) },
        activities = wakeActivities,
        inUse = {
            context.getSystemService(PowerManager::class.java)?.isInteractive == true &&
                context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != true
        },
    )
    val followUps = com.cleo.cleos.ai.FollowUps(context, db, chat, notifier, appScope, wakeActivities) { id -> visible && chatOnScreen == id }
    val freeTopics = com.cleo.cleos.ai.FreeTopics(context, db, chat, notifier, appScope,
        activities = wakeActivities,
        showing = { id -> visible && chatOnScreen == id },
        onEnabled = { later.wantsNotifications.value = true })
    val letters = Letters(db, settings, secrets, chatClient, appScope, written = { later.letterWritten(it) })
    val instantLetters = com.cleo.cleos.data.InstantLetters(db, settings)
    val feedVisits = com.cleo.cleos.ai.FeedVisits(context, db, feedAi, chat, secrets, appScope, wakeActivities, groupChat::busyMember)

    /** Where a tapped notification leads, until a screen has gone there. */
    val opening = MutableStateFlow<Opening?>(null)

    /** A notification about [conversationId] was tapped: its TA and the conversation become current, then the chat shows. */
    fun openConversation(conversationId: Long) {
        appScope.launch {
            val conversation = db.conversations().get(conversationId) ?: return@launch
            settings.setCurrentCompanion(conversation.companionId)
            settings.setCurrentConversation(conversationId)
            opening.value = Opening.Chat(conversationId)
        }
    }

    fun openLetter(id: Long) {
        opening.value = Opening.Letter(id)
    }

    init {
        // Drop any connection baked in by an older private build, then leave the choice to the person.
        appScope.launch { sereinPanel.forgetLegacyConnection() }
        // Also removes a stale timer notification immediately after a backup replaces the DB.
        appScope.launch { focus.active.collect { focus.reconcile() } }
        // The first TA is made from the old settings before anything asks who is being talked to.
        appScope.launch {
            wakeActivities.recover()
            companions.ensure()
            world.initialize()
            favorites.prune()
            // A call the app was stopped in the middle of ended there.
            incomingCalls.restored()
            chat.closeOpenCalls()
        }
        // Notes still waiting and letters on their way get their background work back, if it was lost.
        // Off the main thread: each of these reads the database and talks to WorkManager, and the
        // window should not wait for any of it.
        appScope.launch {
            later.reconcile()
            followUps.restore()
            freeTopics.restore()
            feedVisits.restore()
            worldWritingScheduler.restore()
            worldReading.restore()
            worldAlbumScheduler.restore()
            worldPictureScheduler.restore()
            worldOutsideScheduler.restore()
            worldTopicScheduler.restore()
        }
        // A reply under way is what keeps the app running in the background (ReplyKeeper), and this
        // is where that is decided: it goes up the moment one starts — the person is in front then,
        // and the system lets a service start — rather than when they leave, which is the moment
        // these phones freeze the process and the start never lands. It takes itself down again
        // when nothing is being written (ReplyKeeper).
        appScope.launch {
            kotlinx.coroutines.flow.combine(chat.working, groupChat.working) { private, groups -> private.isNotEmpty() || groups.isNotEmpty() }
                .collect { if (it) ReplyKeeper.start(context) }
        }
    }
}
