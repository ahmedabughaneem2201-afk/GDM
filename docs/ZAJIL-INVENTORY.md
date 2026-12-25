# Zajil Android inventory at bd1f2df

* android/.gitignore · 31edf46fb9688c7ff142deb7bd0093fbe8ae68d6d3708651da4d3ea860ee0b17
* android/README.md · 8fb247bb1cd479f1030fe7c8126f92361ae44a7eab76c01bdf05f634d1d2f3fe
* android/RELEASING.md · 6d474aa4a1e90b2a92186ecd47a6678d340aa9c54ef4473d335384224d407093
* android/app/build.gradle.kts · d600f1582c7883b9c03f07cafb347a606c59db3db56d2adbe893b5228c5b5447
   pin, BuildEngine, build, FetchQuickJs, fetch, digest, CheckManifest, check, elements, NetworkConfig, write
* android/app/proguard-rules.pro · dbda5aea8c69c69f946e6d56e5212e05adb9929889a013c3f4019cdd0a637fb9
* android/app/src/main/AndroidManifest.xml · 1cae724051fe870f57ba9f3f283e5732de085e6881149ab95b3cdb0ce23f4811
* android/app/src/main/assets/blocklists/ads.hosts · 600f949c47f12960968135e77cbeca80e667cbf247083cd1d7dceabcd67bbf5e
* android/app/src/main/assets/blocklists/malware.hosts · dcf34628dbe199562bb78174704e1d13cbdfb02559d27e67b610fc7d36e071e9
* android/app/src/main/assets/blocklists/sequence.txt · 3fc9715a17df1f1016584c67e47bb7c4aa79de1ad4965354cd051da18afd960f
* android/app/src/main/assets/blocklists/trackers.hosts · ee6f36c19b3b3ff46f98a76335ce53b00712e76c670040082e5310446f479e37
* android/app/src/main/assets/browser/finder.js · 786e2f1fab13e29d8ff9ad61174f54266ccefaa13817fe2bdf0f1309efdf0842
* android/app/src/main/assets/licenses/IBM-Plex-Sans-Arabic-OFL.txt · 7e6b2818edbd8f6a01ae80641cc8f16a51080d08fb4e532be3a0b6f74adb07da
* android/app/src/main/assets/licenses/lucide-LICENSE.txt · b495047bd93a9b06913511076f504daba17d5bbeb3e0650f3bb53a4220329c57
* android/app/src/main/assets/licenses/rustls-platform-verifier-LICENSE-APACHE.txt · c71d239df91726fc519c6eb72d318ec65820627232b2f796219e87dcf35d0ab4
* android/app/src/main/assets/licenses/rustls-platform-verifier-LICENSE-MIT.txt · 1c7cf76689c837a68ed8d704994e52a0f2940c087958f860d17f3186afbdcc0c
* android/app/src/main/java/io/github/motalim_ai/zajil/CopiedLinkActivity.kt · a2f044a0a8c8a879b929b4d007ec5991467d84d34896801b3f7671c1c56bc0d1
   CopiedLinkActivity, onCreate, onSaveInstanceState, onWindowFocusChanged, look, nothing, added, settled
* android/app/src/main/java/io/github/motalim_ai/zajil/CopiedLinkTile.kt · e91ea1d11284cdd66ff392680846a7e9e280816e9e6f8d47853a0f5c90e0e242
   CopiedLinkTile, onStartListening, onClick, open
* android/app/src/main/java/io/github/motalim_ai/zajil/MainActivity.kt · 2d960fbbabbf11259f737c3369e73b316d00b493e2474e689fdf3714878790e8
   MainActivity, openInBrowser, onCreate, onNewIntent, onStart, onResume, onPause, onDestroy, download, onWindowFocusChanged, lookAtClipboardSoon, lookAtClipboard, handle
* android/app/src/main/java/io/github/motalim_ai/zajil/ZajilActivity.kt · db38ad31070700e799f1b78d06e9d8186153339ac376eb699b88a836a5291ffd
   ZajilActivity, onCreate, onSaveInstanceState, settled, settledIfDone, Sheets, openInBrowser, added, add, readVideo, pause, resume, startNow, moveUp, remove, askLocalNetwork, askMissingPermissions
* android/app/src/main/java/io/github/motalim_ai/zajil/ZajilApp.kt · 5e68b6990c20e1e81d810f63818f0745666cbe4b078ebde6218c985197a59c6b
   ZajilApp, onCreate, isolated
* android/app/src/main/java/io/github/motalim_ai/zajil/browser/BrowserController.kt · b837d51cfa5f8c1c78f14a8ba28efcb33964a2ec7c26c343ac1563605f2d853c
   PageState, FullScreen, TabInfo, Warning, BrowserController, Tab, open, newTabHome, newTab, switchTo, proceedAnyway, leaveWarning, leaveFullScreen, closeTab, reload, back, forward, close, listTabs, setPage, setPrivate, onPause, onResume, destroy, linkFor, guardWorkers, shouldInterceptRequest, workerRequest, cookieManager, deletePrivateProfile, create, tabOf, count, warn, moved, publish, found, Client, shouldOverrideUrlLoading, onPageStarted, doUpdateVisitedHistory, onPageFinished, onReceivedSslError, onRenderProcessGone, Chrome, onReceivedIcon, onProgressChanged, onReceivedTitle, onShowCustomView, onHideCustomView, onPermissionRequest, onGeolocationPermissionsShowPrompt, onShowFileChooser, EMPTY, random
* android/app/src/main/java/io/github/motalim_ai/zajil/browser/BrowserStore.kt · 616f575c5f4c3305d12f2d38415c4e214681577c0617a3a1a7b258520cc2c1f6
   Shortcut, Visit, HistoryEntry, Bookmark, BrowserStore, setFoundFolded, addShortcut, removeShortcut, visited, forgetVisit, clearRecent, saveHistory, isBookmarked, toggleBookmark, readBookmarks, sitesOf, keepsCookies, forget, forgetAll, saveShortcuts, readShortcuts, presets, defaults, readVisits
* android/app/src/main/java/io/github/motalim_ai/zajil/browser/Finds.kt · 0be0d78175f7cfa7cbe7d13a2016899076d4ad21f64393ebd4a3b7db761a703b
   class, Found, SitePage, Media, Element, PageVideo, Finds, kindOf, isRendition, parseReport, isHttp, site, referrer, sameSite, withVisit, addressOf
* android/app/src/main/java/io/github/motalim_ai/zajil/browser/HostLists.kt · 73dbbea906c8246d7b4c7c72db06edf6a8eef4ae29953a4c3056d89d09a0920c
   class, HostList, matches, read, fnv
* android/app/src/main/java/io/github/motalim_ai/zajil/browser/IconLinks.kt · 1baab1ba9b099ba7b61ee03e047d4372756cbcd0f14005fa3eb58113e0fff5c6
   IconLinks, fileName, acceptable, candidates, declared, Link, attributes
* android/app/src/main/java/io/github/motalim_ai/zajil/browser/Protection.kt · 5d2504d8d188b4cb822686bb2eface8538b8d6d195742991b57aa19c754f7656
   class, GuardSettings, active, BlockedToday, plus, Int, on, Protection, blocked, readToday, adKind, listed, harm, refused, set, setFor, clearExceptions, save, readSettings, load, update
* android/app/src/main/java/io/github/motalim_ai/zajil/browser/ShortcutPresets.kt · 4f5ef086ae80267414de7277bad75d282af8fcf2425b302237ad91a27ca81c3c
   Preset, ShortcutPresets, migrate, droppedSince
* android/app/src/main/java/io/github/motalim_ai/zajil/browser/SiteIcons.kt · d62c19c021ebcd6daa8b3da8d590c7185f73015c190c324d59b330b778ef7b5b
   SiteIcons, fromPage, fetchMissing, remove, removeAll, keep, fetch, read, siteOf, decode, scaled
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/AppPrefs.kt · cd5c372c72425811bb8216ff55a0ebcdf4109edc1f8ca8ad354e7a0137aaee40
   class, Prefs, AppPrefs, update, read
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/BootReceiver.kt · ea4e93211f724d0d770967a3db33c0af4b3090c5d7290fb16efe30bd08e81f18
   BootReceiver, onReceive
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/BrowserLink.kt · c4920be19a7dae6b6be9b9a708a82499d0943196e250f9e3dcf263582ec5e9c6
   class, BrowserLink
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/CopiedLinks.kt · 1e5781d5eab00cb425c739ca258da249c77551c6510482ff20683c0743a8cc8d
   CopiedLinks, Copied, Unavailable, Seen, NoLink, Link, isNew, shouldOffer, read, hash
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/Download.kt · 072a4b519b0b30159455c450ef543efbefbfb9b4db458732d5b9b9f0c811182e
   class, Download, toJson, fromJson, listToJson, listFromJson, shortLink, JSONObject
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/DownloadCenter.kt · a7ca16780b4100e5dacb1908bf2f9fbcd5d140d0f078cf4a47328f33f87b0aa1
   DownloadCenter, folderOf, add, probe, addVideo, streamsOf, addPlaylist, readPlanned, cookiesFor, insert, pause, resume, startNow, moveUp, resumeInterrupted, resumeAll, runQueue, stopQueue, moveToQueue, stopAllQueues, createQueue, deleteQueue, inQueue, rulesOf, removeFinished, pauseAll, stopWithoutService, openSchedule, cancel, remove, hasInterrupted, keepsService, find, waitOf, pump, startAll, startStreams, relinkAndStart, fail, merge, enqueue, planJobs, publish, isRunning, stopEngine, startHls, progress, stopping, stoppedAs, editStream, EngineListener, started, finished, paused, failed, ended, edit, change, save, load, engineId, split, safeName, Download
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/DownloadService.kt · 53aeefa18d29566adfd51d8a52ebfe55fcac6150fa17f39607b63865a56a52fe
   DownloadService, onStartCommand, goForeground, show, onDestroy, onTimeout, ensure, start
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/FileNames.kt · d5d11d58260dd16e3b277c721e6035dd731272e06106813d2d20f7ef2c4ca61d
   FileNames, folder, withType, display, marks, rightToLeftFirst, isRtl
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/Links.kt · b235582553260a582ae427c18341b7c6b7821ab10020251b9b572f569f83ba58
   Links, first, hasHost
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/LocalNetwork.kt · 3693d0a28aa035516d97276a8156e494b1342f6c5252906093c86d338545af81
   LocalNetwork, isGranted, isLocal, hostOf, isLocalHost, isLocalAddress, literal
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/NetworkWatch.kt · f6c50144f1d6cda55e36ad85d5a72ea09581a255e3bab8d8cebf47154cd01ba4
   NetworkWatch, onCapabilitiesChanged, onLost, current, stateOf
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/Notifications.kt · 993e57ae0dd81dd417bc3f87ae719d80e46c74a943478136c92dfbd83779433c
   Notifications, createChannels, progress, showStopped, showScheduleDue, hideStopped, sizeText, openApp, service
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/Publisher.kt · 7345ee5f6f266dd8b059ea743139f6e256b7d7e079a580f57bd92fc1e501f913
   Publisher, Published, publish, folderName, shownTree, mimeType, throughTree, childFolder, throughMediaStore, throughPath
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/QueueJobService.kt · 9e66ac94b138d2a44706d9de4bb9eb8c723368b50846e392369db841002398cc
   QueueJobService, onStartJob, onStopJob, plan
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/QueuePlan.kt · 6663e42327515c4358fef92adf5f298aacc5b81f4dcc73408ebad2af508da8db
   Queue, QueueRules, NetworkState, allows, class, QueuePlan, toStart, queueOf, queued, waitOf, nextStart, movedUp
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/QueueSettings.kt · b368761401621d2a709e684c038db521b40dd3d390c5e4c6a6ab64f92ac5d3b7
   QueueSettings, queue, update, create, rename, delete, save, read, toJson, fromJson, daysOf
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/ResumeAllActivity.kt · d31007b61d62a87beb940736f57bf7fb271692123da1b705a211ee285735388a
   ResumeAllActivity, onCreate
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/SaveFolders.kt · b3a3a856c989fde1c5d645a353debd2267e177fae10a1f107f6aff562bcfba0f
   class, of
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/Speed.kt · 8648a23c5970f0dac500d4bf820a75f2d4253298756543f7f981871faa5b092f
   Speedometer, Mark, report, keepOnly, publish
* android/app/src/main/java/io/github/motalim_ai/zajil/downloads/VideoJob.kt · 84782af4a8fe406fbe41b946d2366a59bdb528d8077430baa2a9ee5ca30f2b7e
   Stream, toJson, fromJson, VideoJob, PlaylistPlan
* android/app/src/main/java/io/github/motalim_ai/zajil/engine/Tls.kt · 3f049e19a082c8216132641aafc0561d227498362497de9bbed04cbceed2f79e
   Tls, init
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/AddSheet.kt · f9f6b8f4bad8358792d7c9cffda91ab2e3c2d7ccd67179c144b802d465b55675
   class, Offer, Found, Nothing, Looking, Info, Failed, AddSheet, LinkField, FileBox, IsolatedName, filter, originalToTransformed, transformedToOriginal, infoLine, Chips, SavedIn, When, isLink, nameFromLink, pasted
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/BrowseLists.kt · 0ca7197ae0a91b64dd807636a7bf6d7872d42976d2ba3279f3ecd5895136f885
   TabsButton, isMotalim, SiteBadge, SiteRow, RowClose, TabsSheet, HistorySheet, BookmarksCard
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/BrowseScreen.kt · 677d06244627a35ad772af1bbc0547417b82163b1dee20871616ce60fc22a65a
   BrowseScreen, BrowseHome, AddressField, SiteTile, AddTile, AddSiteSheet, BrowsePage, AddressBox, PageBar, pressed, Modifier, BarButton, FoundButton, FullScreenVideo, Context, FoundSheet, FoundRow, tagOf, describe, hostOf, extOf, nameOf, clock, SignInsSheet
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/DownloadsScreens.kt · d877a6c05908c9fd0a2d5fbefd09a5a44a45061f82e09cdc1aabf574ea1a4ec4
   stageColors, DownloadRow, pillText, kindChip, kindName, rowDetail, detail, finishedText, dayOf, problemText, shortText, filterName, openFile, Day, On, Earlier, AllDownloads, dayName, MenuItem, DetailsScreen, pillOrStatus, RowScope, InfoRow, Bottom
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/HomeScreen.kt · 6e0adc1f3107a891a57926217b3a62040a5f448722f32517229f50c90c6c1ac6
   class, DownloadActions, add, pause, resume, startNow, moveUp, remove, HomeScreen, Header, Hero, LayeredCard, HeroPill, SwipeToPause, Tiles, RowScope, Activity, rememberPlaces
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/Icons.kt · e208ff3609e32d734bf04d7ec3dcbd87193dabbf49b029e4dc60d9363740f93c
   class, Look, circle, rect, look, lineIcon
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/Kinds.kt · 1e34b1ed15ab1ce38701dbb202efbb457c297d3c68c8b1d892ae80608aa95ecc
   class, ofName, of, matches
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/Parts.kt · 31ad36ed667236ef77aa1ba787edea9f757c2b2d0cafb63a17f4cf95396e15db
   ZText, Modifier, DrawScope, ZBackground, ZajilLogo, ZIcon, IconCircle, HeaderButton, TabHeader, SubHeader, SectionLabel, ZCard, RowLine, SettingRow, ZSwitch, Pill, FilterChip, Stepper, StepButton, MainButton, QuietButton, SoftButton, ZSheet, SheetTitle, SheetClose, ChoiceRow, Radio, ZField, ThinBar, Note, QuietNote, timeText, sizeUnits, reducedMotion
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/PlaylistSheet.kt · cdbbde60e66d3a86656c192bf4b43d7f98787a18c71a13acb2ae228ecc7ede87
   AskListView, PlaylistView, playlistQuality, EntryRow, Thumb, CheckBox
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/ProtectionViews.kt · 1a49e0aa0bace1bd3d3b8b653bd8974e9b9e0099bb83a6174eb2f46cbb9a9fc0
   guardTitle, guardHint, guardIcon, listsDate, count, ProtectionScreen, RowScope, ProtectionSheet, WarningScreen
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/QueueScreen.kt · 2076c9ca087a7b231ae92d5fcdf445601b4012c69ca3f54c8f8b53d61e5634e4
   QueueScreen, queueLine, queueState, MainQueue, ColumnScope, PanelRow, Days, OtherQueue, queueName, NameSheet
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/Root.kt · 85d710794341d51ee543770a24a972eff1c7bef68ab8689db851a5706cf2aebc
   class, ZajilScreen, barPath, BottomBar, TabWell, ChosenBlob, TabButton
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/SettingsScreen.kt · aba7dfcb7cb1917894056b23027e08b42401714751b2f715bdd7c75f470e5726
   class, SettingsScreen, LanguageSheet, Group, VideoTools, ToolsState, Idle, Checking, Latest, Failed, Done, Offered, lookName, languageName, appLanguage, setAppLanguage, releaseFolder
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/Theme.kt · caef7b100bad1824d6f641eeb9b683b577cd107cdd69126fc2216257b5f6a078
   ZajilColors, Z, Typography, TextStyle, isDark, ZajilTheme
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/Units.kt · 8b2ec0b50797ec425275e0423c8ea07078cafc55c1aa008c7b68d49e78e34769
   SizeUnits, Units, number, size, rounded, progress, left
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/UpdateViews.kt · de838a4d0bb5542b2df0cf6483f21734860ecc6b3406dbefe45435dedab69374
   UpdatePrefs, prefs, auto, setAuto, due, AppUpdateRows, UpdateCard, UpdateSteps, PromiseNote
* android/app/src/main/java/io/github/motalim_ai/zajil/ui/VideoSheet.kt · 8d10e92bbfaa4d66102442c6da31c37b7fe12829cfc572b44acf5f7fbde8ef4b
   VideoSheet, Reading, Ready, AskList, Playlist, Refused, VideoSheetView, Choice, Header, SoundRow, qualityLabel, duration, soundLabel
* android/app/src/main/java/io/github/motalim_ai/zajil/update/AppUpdate.kt · 818a8abf79948e948f96fd47eaedc1505bbfcae54f21b1291452dc699cacca24
   AppUpdate, State, Idle, Checking, Latest, Offered, Downloading, Ready, Failed, check, download, install, installFailed
* android/app/src/main/java/io/github/motalim_ai/zajil/update/Https.kt · d0a12dd3ec40ea32ffc732e3f6877b526322685b1914eba8f3813764f6d20958
   Https, TooLong, bytes, toFile, sha256, hex
* android/app/src/main/java/io/github/motalim_ai/zajil/update/UpdateReceiver.kt · 86cf69e5bfebcaee26815d65e21689f67cede5a0a4426313eda592e24322e2a5
   UpdateReceiver, onReceive
* android/app/src/main/java/io/github/motalim_ai/zajil/video/JsBox.kt · c06e302bfce5d3ea64a9ea0d445d4d5a55468c949292d88e2f280e354ae3a3bb
   JsRun, JsBox, Runner, run, loads, Bound, service, onServiceConnected, onServiceDisconnected, onBindingDied, onNullBinding, runIsolated, call, readCapped, copyCapped, JsBoxService, onTransact, onBind, runQuickJs
* android/app/src/main/java/io/github/motalim_ai/zajil/video/Muxer.kt · ae44e2ace775fb37210336f3b5030af4a40a6f0ef3bba62f191770e2bce24cbc
   Muxer, hasRoom, merge, remux, flagsOf
* android/app/src/main/java/io/github/motalim_ai/zajil/video/Playlist.kt · 8b85cf1a2323ce422114c2bbd96cc326157f2e3681cc6bcf86a6e9218fa0b50d
   PlaylistEntry, PlaylistInfo, Page, Video, Playlist, parse, JSONObject, PlaylistLinks, isList, listOf
* android/app/src/main/java/io/github/motalim_ai/zajil/video/ToolsUpdate.kt · 32d1870985c6cce1fb4203d2fd83f16a1e7f371bb4b910eb5b5c52549d18750c
   ToolsUpdate, ytDlpUrl, folder, ytDlpZip, kept, Offer, check, apply, fetch, sha256
* android/app/src/main/java/io/github/motalim_ai/zajil/video/Video.kt · 2d6381bf424fa5711fb30040313f45f8636df80684f2ed8c1a86b17af697ddcf
   Format, VideoInfo, parse, JSONObject, VideoError, Sound, class, Picked, VideoChoice, muxable, fits, wholes, silent, playlists, qualities, hasSoundOnly, sounds, pick, forPlan, containerOf, VideoPages, isVideoPage, expiresSoon
* android/app/src/main/java/io/github/motalim_ai/zajil/video/VideoProblems.kt · a704771b3a8d0195266ba138729b7597e222f13fdd3b2d2b54dd37c7457ef020
   class, VideoProblems, of, forLog
* android/app/src/main/java/io/github/motalim_ai/zajil/video/YtDlp.kt · d2ff2202811cfd77e2ce0072b70eb276ba5c21188c7a5572b347020bab710866
   YtDlp, read, readPage, HlsListener, progress, stopping, HlsEnd, Done, Stopped, Failed, downloadHls, version, python, cacheDir, quickJs
* android/app/src/main/java/org/rustls/platformverifier/CertificateVerifier.kt · 1f3ced7a4b580eb81e12883cb783c326f55badec10f06253b95f9485375cafcd
   class, VerificationResult, directly, CertificateVerifier, createTrustManager, makeLazyTrustManager, verifyCertificateChain, verifyCertUsage, hashPrincipal, isKnownRoot
* android/app/src/main/python/zajil_video.py · a0628d0b40a7d5bb4c79a5650b21745e445f7c92fc545f68ac003656232f1726
   _NoLog, debug, info, warning, error, _guarded_getaddrinfo, _guard_hosts, _origin_referer, _quickjs_in_box, run, _prune_players, formats, _playlist, version, _snapchat_spotlight, _site, _add_cookies, _Stopped, download_hls, hook
* android/app/src/main/res/drawable/ic_launcher_background.xml · 2901d682fa9995420f940a18a10dc615a0cce0aa532120b678c7ec7b681e2b38
* android/app/src/main/res/drawable/ic_launcher_foreground.xml · 974ed7fd0bde1ed91f9301d862ee1a0185cd3f193346b781e407699085781d08
* android/app/src/main/res/drawable/ic_launcher_monochrome.xml · cdeb69bd3b23f5f6e7903624573fb74de2a7ecc12940b0de1f127fe80b0b0a96
* android/app/src/main/res/drawable/ic_motalim.xml · c0f7061dba0c1fb82adb04025d4738ef7347904c0ef27fafb90ce5eef38e13bd
* android/app/src/main/res/drawable/ic_stat_zajil.xml · 25db79466a2f619fbc1fd087659bf17a87720a1dae85b020296d7f7c19c62920
* android/app/src/main/res/font/plex_arabic_bold.ttf · 691e0c891a38637ae6bbdb69700f8042cb0724a137bee615068ffdb92244f61f
* android/app/src/main/res/font/plex_arabic_medium.ttf · b8363ab9f733dfa4f8e96b8b2102c24b5cf4110fb96d1d3d9a9412f6fb49cf74
* android/app/src/main/res/font/plex_arabic_regular.ttf · 6f611412270a132bbac838da9259d4c68569b4175f3b3b8fa3fa36a30b56dab9
* android/app/src/main/res/font/plex_arabic_semibold.ttf · 597bd5502e5997be4414e4c9c88834b30ff3784250c84f20bce2b20e53ebd467
* android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml · ada31da9e23f4520f3753e71ca23799a107431473daa3774b6cecac26847260c
* android/app/src/main/res/values-en/strings.xml · 834bb18ffc7ade4a08c158e1513fd1ade8a05340df3559a5f7c479ae4163f762
* android/app/src/main/res/values-night/colors.xml · abce1d598ac63ce609016e5d96f2fbdb03adcf75feb02df116afb3ae9590ee62
* android/app/src/main/res/values-night/themes.xml · 8474f21f596ef54100608068b30e8b2e68494ac3279632f7b6b6d550bbba7b29
* android/app/src/main/res/values/colors.xml · 7920d7473eaa858df6d8c50081ef3cd936f9e565c3bb96f14a75afe8cae27bf8
* android/app/src/main/res/values/strings.xml · 0ceb4b7e0159081b4cb561edde87048ffeb21cbc400d7922f8cce78649b5e646
* android/app/src/main/res/values/themes.xml · 0f02f77ae27a6f2cc5da318f759a25aa6ef71f1e39db9fda4a9bfe451fe2a103
* android/app/src/main/res/xml/data_extraction_rules.xml · 8a4906ebf99bea8cc602926490528cb8f0b755328c9353a30db4fe184d98bd0c
* android/app/src/main/res/xml/locales_config.xml · ad4f906a39489d001647b995221ca4aef2262f75dbf818a9077c05a63b4f8ce0
* android/app/src/test/java/io/github/motalim_ai/zajil/browser/BlockedTodayTest.kt · b781d88c81b02ce486c07c546ed8a5257914782f3192e26e1efa003fb550d773
   BlockedTodayTest, countsEachListOnItsDay, aNewDayStartsFromZero, aHugeCountStops
* android/app/src/test/java/io/github/motalim_ai/zajil/browser/FindsTest.kt · 7a057e1b31f0fc1fa2862e6596b512f30a4ab7abc442f11702ecf4fb9ffdebfa
   FindsTest, mediaRequestsByTheirExtension, renditionsAsTheExtensionKnowsThem, aReportWithThisTokenIsRead, anotherScriptsMessageIsNotAReport, aReportsFieldsAreBoundedAndOnlyHttpAddressesKept, aFeedVideosPageIsKeptOnlyWhenItIsAVideoPage, cookiesGoOnlyToThePagesOwnSite, theAddressFieldOpensAnAddressOrSearches, aPageIsListedOnceInTheRecentList, a_referrer_has_no_fragment_and_no_user
* android/app/src/test/java/io/github/motalim_ai/zajil/browser/HostListTest.kt · e556c4572d3d26d96e611fc58e17a843cae64a6dbc7b8bab93288c5897c4e011
   HostListTest, list, a_host_and_what_is_under_it_match_and_a_kept_one_does_not, the_roots_dot_and_capitals_do_not_escape_the_list, an_empty_list_matches_nothing, the_shipped_lists_are_read_and_match, youtubes_ads_are_let_through_by_default
* android/app/src/test/java/io/github/motalim_ai/zajil/browser/IconLinksTest.kt · 32e519cf30466ce3c9437764ed11ad4efadc9e34b32e3b6d588b290ff6f1ed8f
   IconLinksTest, only_the_sites_own_https_icons_are_asked_never_a_service, declared_icons_come_first_touch_icon_then_by_size_svg_left_out, an_icon_file_is_named_only_by_a_plain_site
* android/app/src/test/java/io/github/motalim_ai/zajil/browser/ShortcutPresetsTest.kt · 57c4f1f59e2bd331dda962d948517e13463b7f618487887299d32fa3a6c0e2f8
   ShortcutPresetsTest, a_changed_home_loses_vimeo_and_soundcloud_and_gains_snapchat_once, a_vimeo_the_user_added_stays, the_owners_channel_comes_once_to_a_changed_home
* android/app/src/test/java/io/github/motalim_ai/zajil/downloads/CopiedLinksTest.kt · 48f74d270eb27439205d638e2a78f85b91e55aeef88ad68dba1d5be0bee53f50
   CopiedLinksTest, aCopyAfterTheLastLookIsNew, aPhoneThatGivesNoTimeLooksAtTheTextEveryTime, theLinkLastOfferedIsNotOfferedAgain, aLinkAlreadyInTheListIsNotOffered, onlyAHashOfTheLinkIsKept
* android/app/src/test/java/io/github/motalim_ai/zajil/downloads/DownloadJsonTest.kt · da453a4b3f27a41dbb3cbc53e167664dacc531c4337c841d1e2f5a466f3746b6
   DownloadJsonTest, a_complete_download_not_saved_stays_so_after_a_restart, a_list_from_before_the_field_reads_as_saved
* android/app/src/test/java/io/github/motalim_ai/zajil/downloads/FileNamesTest.kt · 673fa6af63e01850289f7889c88df38fab082eaff699a4468d23ee3408d28256
   FileNamesTest, anArabicNameKeepsItsNumberAndExtensionTogether, theExtensionOfAnArabicNameIsOneLeftToRightUnit, aLatinNameReadsLeftToRightEvenWithArabicInIt, anArabicNameWithNothingAfterIt, theMarksAreOnlyAdded, aCdnNameGetsItsMediaExtension
* android/app/src/test/java/io/github/motalim_ai/zajil/downloads/LinksTest.kt · 8cce67af974bc7138a21bfbddc0d37c989b857b5658ea763a7f027a8e74afca4
   LinksTest, the_link_in_shared_arabic_text_without_the_sentence_around_it, a_link_in_brackets_or_quotes, the_first_of_several_links, no_link_is_null
* android/app/src/test/java/io/github/motalim_ai/zajil/downloads/LocalNetworkTest.kt · f96de10b27e1175eaf876e69764f689f59aba415d07e5b53fb8beb4464f6e6b5
   LocalNetworkTest, private_and_link_local_addresses_are_local, public_and_loopback_addresses_are_not, home_network_names_are_local, internet_names_and_localhost_are_not_by_name_alone
* android/app/src/test/java/io/github/motalim_ai/zajil/downloads/QueuePlanTest.kt · 7f1f00e9c3205f28ad0cca10a9b4ecb7c38760a7ea88cca28bb28baad6742211
   QueuePlanTest, queued, running, at_most_the_limit_in_queue_order, running_downloads_take_their_room, the_order_not_the_id_decides, wifi_only_waits_on_mobile_data_and_starts_on_wifi, nothing_starts_offline, a_scheduled_queue_waits_until_it_opens, a_limit_below_one_still_runs_one, each_queue_starts_its_own_by_its_own_rules, a_download_of_a_queue_that_is_gone_is_the_main_queues, moving_up_swaps_with_the_one_before, the_next_start_is_today_if_still_ahead_and_tomorrow_if_passed, the_next_start_skips_the_days_left_out
* android/app/src/test/java/io/github/motalim_ai/zajil/downloads/SaveCategoryTest.kt · 88daf554ed62f6305551c0ea36e74275219c04960299c8e60934fbef0025776d
   SaveCategoryTest, a_file_goes_to_the_desktops_category_by_its_extension
* android/app/src/test/java/io/github/motalim_ai/zajil/downloads/SpeedometerTest.kt · 6d4c734dbf1daa71dc001af5b0475724a6d481a27a6f5e8f578b7c1487c0b8af
   SpeedometerTest, theFirstReportHasNoSpeed, measuresOverHalfASecondAtLeast, smoothsAJump, startingOverForgetsTheSpeed, forgetsWhatStopped
* android/app/src/test/java/io/github/motalim_ai/zajil/ui/KindTest.kt · d5787919aa5317a89337cad382ba234b2f9ad9a64e9bb296b05f3211d3437efb
   KindTest, kindsByExtensionInAnyCase, noExtensionIsAFile
* android/app/src/test/java/io/github/motalim_ai/zajil/ui/UnitsTest.kt · ac1fab8d96a97be154b4715122a7a3a8f54cb7929f88f3040740cb9e4a87ddd2
   UnitsTest, sizesAsTheDesignShowsThem, theUnitIsChosenAfterRounding, aWholeNumberHasNoFraction, hugeAndNegativeSizesDoNotBreak, progressWritesTheUnitOnce, timeLeft
* android/app/src/test/java/io/github/motalim_ai/zajil/video/JsBoxTest.kt · 73db9b9d121391e10135396066fbb71ec771db0345b6ed722e996ccf77f454b2
   JsBoxTest, output_is_read_up_to_its_cap_and_the_rest_is_dropped, a_script_is_copied_up_to_its_cap, the_bootstrap_takes_std_and_os_away_before_the_script_runs
* android/app/src/test/java/io/github/motalim_ai/zajil/video/PlaylistTest.kt · b0d640448cf76bc0293eea5e070a22fbf86437376d0d6a6dd4f9856e95690cd5
   PlaylistTest, a_listed_playlist_is_read_with_its_entries_bounded_and_checked, a_video_in_a_list_offers_the_list_and_a_list_is_known, a_playlists_folder_name_is_safe
* android/app/src/test/java/io/github/motalim_ai/zajil/video/VideoChoiceTest.kt · 0bb1fade760e9a3db2b72c7bbd24f1d8ae40ff22acfecf9b9dabd48c12cc389a
   VideoChoiceTest, video, sound, info, the_qualities_are_the_heights_that_can_be_joined_highest_first, h264_with_aac_in_mp4_comes_first_at_a_height, vp9_takes_opus_into_webm_when_only_vp9_has_the_height, the_videos_own_sound_is_offered_first_then_the_dubbed_ones, a_dubbed_sound_picks_that_language, the_plain_sound_wins_over_the_range_compressed_one, sound_only_is_m4a, no_pair_is_null_and_the_size_adds_both_streams, youtube_pages_are_video_pages_and_files_are_not, a_link_about_to_expire_is_known_by_its_expire, whole, whole_files_x_style_are_offered_by_height, a_whole_file_without_height_is_the_pages_file_facebook_style, pictures_with_no_sound_to_join_are_not_offered_facebook_as_read_on_the_phone, joined_streams_still_come_first_when_a_page_has_both, a_silent_video_is_offered_by_its_pictures_instagram_as_read_on_the_mac, instagrams_vp9_with_only_aac_is_not_offered_owners_samsung, dash_streams_are_joined_and_a_direct_file_comes_first, a_playlist_plan_takes_the_nearest_height_and_falls_back_to_the_own_sound, hls_is_one_stream_saved_as_mp4_never_joined, a_formats_own_cookies_are_kept_for_its_download, the_desktops_video_sites_are_video_pages
* android/app/src/test/java/io/github/motalim_ai/zajil/video/VideoProblemsTest.kt · e0695c6342cc0c55fb5690ecb30923b03130f29cca97b06f61d953f559e2ad43
   VideoProblemsTest, facebooks_cannot_parse_data_is_a_post_to_sign_in_for_owners_report, yt_dlps_words_map_to_ours_cause_first, the_log_line_has_no_address
* android/build-engine.sh · d99ce71ede4db493888e681c14013f9e35d5b7dfbea66dd5d1ace9d9202a6f19
* android/build.gradle.kts · f5d783abdb3756adb482129df038f6e12adb50c807341ecaaf2d29c6681890d7
   
* android/gradle.properties · a7139048d3750fd3a843d00d11ae82554b242f9f3d7d3acdecdf53e6986e33f2
* android/gradle/libs.versions.toml · 3352b8f48a52dece1ca98729856b392254c948173525f040ef1238cbfc463976
* android/gradle/wrapper/gradle-wrapper.jar · 3b8a25775a69158b5ad2b1d17a80a88dc7b40a352a73eb27d06c612a7ce68e98
* android/gradle/wrapper/gradle-wrapper.properties · 70839bbe38c101499b2c65ee26c17365e01daa5bef158aded54c661f966dcdf3
* android/gradlew · a5a5c199ba02189ae8c46a334223371a20599d9c298ef65e7540ede4a3f72d59
* android/gradlew.bat · f17917f8dbe61182b149273ee78090fec1197442c3f38276af907bfa5190db16
* android/make-icons.py · c7c52aa60e8f4c705c859b4d19d9fb9f775dc25581864d067bc730c063cca75b
   bird
* android/network-security-base.xml · a81434f9139f3780412c358d1cc782fe25339182d3dc141b35413f23d2b29f6a
* android/ocsp-hosts.txt · c87df16659275cd11413274a5f9dcfc8fcd81366e2e3403c495d6493aa60c81d
* android/release-notes/0.3.0.txt · cf404edfab8670eaaf8ed28ccff5126f4d76923292349516621ff124018b106e
* android/release-notes/0.4.0.txt · b5fc9c960caf80d7876f65c5bf5e31579a44aaf25fac81baba45411547e9b0c2
* android/settings.gradle.kts · 6727d7ad3d065da4233c0153416dd5202668726a82467e8a9e86e63c10154e47
   
* android/signing-cert.sha256 · 4e7b4adb6f98755c385ed230bbcabd74e41a3e7efe70398b8e200a0ff768319c
* android/version.txt · 40b8eb4000a913a7791090535f291d3d369874162a89ef3c9e3d4e887a1b9e79
* crates/zajil-android/Cargo.toml · 4d177374c34331db0a85bb5ce61edd1f83a0e2ec4c3ef29b08cbf59c9764a13a
* crates/zajil-android/examples/emulator_server.rs · fc6d06e4322543e2861b3f4def989a6e3e78be71835183f148289e0644ae0ba8
   main, serve_dir, encoded, hex
* crates/zajil-android/examples/sign_for_test.rs · 0e18436ffc3d41c9d33246b7ff7aa4495c7e577e6b354f10662b606924d3b63d
   main
* crates/zajil-android/src/bin/uniffi-bindgen.rs · 55a5501b6239f6f219489db85de7ead6d2bf0c927f4fa1cfd674779e33d59c31
   main
* crates/zajil-android/src/lib.rs · fd0a68e58d8d1f964a148e86cf8e816b70033c9cdd920831a7a3e6b0a1722d1e
   Problem, refused, started, progress, finished, paused, failed, Tuning, EngineError, LinkInfo, Downloads, Job, apply, browser, new, start, start_tuned, resume, resume_tuned, refresh_link, pause, is_running, running, set_speed_limit, set_host_check, probe, probe_tuned, with_engine, guard, lock, run, describe, is_certificate, text
* crates/zajil-android/src/lists.rs · c2eab3fe97e3c71fded024245822f83633291d647b27515015ef490c798f26ea
   AndroidLists, ListFile, Raw, RawList, check_android_lists, checked
* crates/zajil-android/src/parts.rs · efb05f2fae7c0c4d99c4184ce267e313a8ed278e135bf3e344d91007a2d3957a
   segment_parts, fractions, state, each_part_in_order, unknown_end_gives_nothing, huge_values_do_not_overflow, written_state_file_is_read, missing_or_damaged_file_gives_nothing
* crates/zajil-android/src/tls.rs · 41d9985e497fe2ad3ca4b39e0fd3176be5aebf40eaff430d291047e2d1486368
   Java_io_github_motalim_1ai_zajil_engine_Tls_init
* crates/zajil-android/src/tools.rs · de13dd779a7d17d695345c2b27a502fc86a2621f1b5b6ad567ae93b68a7387d3
   AndroidTools, Raw, RawYtDlp, check_android_tools, checked
* crates/zajil-android/src/update.rs · 4d6bfe0ba4c7c97b633f739d8d8fbb73c94d58340a6032eee930033dcb6d2b8b
   AndroidUpdate, Raw, check_android_update, checked, is_version
* crates/zajil-android/tests/downloads.rs · 3ccc35f7e25fc2fae1388c810ad3b1ae761f68e1f0965c718057443c0ef1b400
   Heard, Ears, new, hear, started, progress, finished, paused, failed, wait_for, random_body, sha256, dir_text, downloads_a_file_and_the_sha256_matches, pause_then_resume_asks_only_for_the_rest, starting_a_running_download_again_does_nothing, https_with_a_trusted_certificate_downloads, https_with_a_self_signed_certificate_fails_on_the_certificate, https_with_an_expired_certificate_fails_on_the_certificate, a_link_zajil_cannot_download_is_a_bad_link, a_tuned_start_takes_the_name_it_is_given, a_new_link_to_the_same_file_keeps_what_was_downloaded, probe_tells_the_name_the_size_and_that_it_resumes, probe_says_when_a_file_cannot_resume, probe_says_when_a_link_leads_to_a_web_page, probe_of_a_link_zajil_cannot_download_is_a_bad_link, the_speed_limit_slows_every_download_and_can_be_lifted, the_browsers_cookies_and_page_go_with_a_tuned_download, the_browsers_cookies_never_follow_a_redirect_to_another_host, a_tuned_probe_sends_the_browsers_cookies, Refuse, refused, a_harmful_host_is_never_asked_nor_followed_to
* crates/zajil-android/tests/lists.rs · 14d969e95d60071ac84a70d0ae527a94f854dd919a7768348c86bd76f2302199
   file, entry, check, a_good_newer_file_is_taken, the_projects_keys_refuse_a_file_signed_by_another, odd_files_are_refused_even_when_signed
* crates/zajil-android/tests/support/mod.rs · 42dacd7bdd4b302264e359669467eb35c61b9b253681ce0847520340efab8d03
   key, public_key, sign
* crates/zajil-android/tests/tools.rs · b0c2b482ccc1e0ccb8195d05fe1eeb15d9d7b99aed6563adf37867534d6cf34e
   list, check_with_test_key, a_good_newer_list_is_taken, the_projects_keys_refuse_a_list_signed_by_another, a_list_changed_after_signing_is_refused, a_list_no_newer_than_the_one_kept_is_refused, odd_lists_are_refused_even_when_signed
* crates/zajil-android/tests/update.rs · ef6e6e963b9d88bc6171798f51567e990ff28089f99d1979dc6dcd3a7d26fc68
   update, good, check, a_good_newer_update_is_taken, the_projects_keys_refuse_an_update_signed_by_another_key, a_debug_builds_test_key_is_taken_and_an_empty_one_is_none, the_same_or_an_older_version_is_refused, an_update_changed_after_signing_is_refused, odd_updates_are_refused_even_when_signed
* crates/zajil-android/uniffi.toml · eba90094fbdfd5b33528e9afbe01a8edb4bd01aeb0afc202061762383bd6e5d6
