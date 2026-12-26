import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.reandroid.apk.ApkModule;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import java.io.File;
import java.util.*;

import static com.android.tools.smali.dexlib2.Opcode.*;

// Independent readback of the rebuilt APK.
class VerifyMusic {
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static Set<String> names(ResXmlElement root, String tag) {
        Set<String> names = new HashSet<>();
        var elements = root.getElements(tag);
        while (elements.hasNext()) {
            var name = ((ResXmlElement) elements.next()).searchAttributeByResourceId(0x01010003);
            if (name != null) names.add(name.getValueAsString());
        }
        return names;
    }

    static String ref(Instruction i) {
        return i instanceof ReferenceInstruction r ? r.getReference().toString() : "";
    }

    static void verifyManifest(ResXmlElement root) {
        var application = (ResXmlElement) root.getElements("application").next();
        var services = names(application, "service");
        var receivers = names(application, "receiver");
        String push = "com.yandex.metrica.push.";
        check(services.containsAll(List.of(push + "service.PushJobService", push + "service.PushService",
            push + "firebase.MetricaMessagingService", "ru.yandex.music.push.update.YaMetricaMessagingService")) &&
            receivers.containsAll(List.of(push + "core.notification.MetricaPushBroadcastReceiver",
                push + "core.notification.TtlBroadcastReceiver")) &&
            names(application, "activity").contains(push + "core.notification.MetricaPushDummyActivity"),
            "Push delivery, actions or expiry missing");
        check(!receivers.contains(push + "core.notification.MetricaPushNotificationStatusChangeHandler") &&
            services.stream().noneMatch(n -> n.startsWith("io.appmetrica.analytics.")) &&
            names(application, "provider").stream().noneMatch(n -> n.startsWith("io.appmetrica.analytics.")),
            "Analytics service, provider or observer left in manifest");
        var blocked = new HashSet<>(List.of("com.appsflyer.MultipleInstallBroadcastReceiver",
            "com.google.firebase.sessions.SessionLifecycleService"));
        var elements = root.recursiveElements();
        while (elements.hasNext()) {
            var element = (ResXmlElement) elements.next();
            var name = element.searchAttributeByResourceId(0x01010003);
            if (name == null || name.getValueAsString() == null) continue;
            String value = name.getValueAsString();
            check(!Set.of("com.appsflyer.referrer.INSTALL_PROVIDER", "com.yandex.android.advid.IDENTIFIER_SERVICE",
                "com.yandex.preinstallsatellite.appmetrica.AppMetricaContentProvider").contains(value), value);
            if (blocked.remove(value)) {
                var enabled = element.searchAttributeByName("enabled");
                check(enabled != null && !enabled.getValueAsBoolean(), value);
            }
        }
        check(blocked.isEmpty(), "Missing component check " + blocked);
    }

    static int verifyConfig(com.android.tools.smali.dexlib2.iface.Method method) {
        String type = method.getDefiningClass();
        if (!method.getName().equals("<init>") || method.getParameterTypes().size() != 1) return 0;
        var flags = new HashSet<>(List.of("dataSendingEnabled"));
        if (type.endsWith("/AppMetricaConfig;")) flags.addAll(List.of("advIdentifiersTracking",
            "locationTracking", "sessionsAutoTrackingEnabled", "appOpenTrackingEnabled"));
        Instruction prev = null;
        for (var i : method.getImplementation().getInstructions()) {
            if (i.getOpcode() == IPUT_OBJECT && i instanceof ReferenceInstruction field &&
                field.getReference() instanceof com.android.tools.smali.dexlib2.iface.reference.FieldReference f &&
                flags.remove(f.getName())) {
                check(prev instanceof OneRegisterInstruction v && prev.getOpcode() == SGET_OBJECT &&
                    ref(prev).equals("Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;") &&
                    v.getRegisterA() == ((TwoRegisterInstruction) i).getRegisterA(), "AppMetrica " + f);
            }
            prev = i;
        }
        check(flags.isEmpty(), "Missing config flags " + flags);
        return 1;
    }

    // Scan all callers, including obfuscated classes outside the owners known by the patch.
    static void verifyNetwork(com.android.tools.smali.dexlib2.iface.Method method, Set<String> pending) {
        var type = method.getDefiningClass();
        Instruction prev = null;
        for (var i : method.getImplementation().getInstructions()) {
            if (i instanceof ReferenceInstruction r && r.getReference() instanceof MethodReference m) {
                boolean sensitive = switch (m.getDefiningClass()) {
                    case "Landroid/telephony/TelephonyManager;" -> m.getName().startsWith("getSim") ||
                        m.getName().startsWith("getNetworkOperator") || switch (m.getName()) {
                            case "getNetworkCountryIso", "getCellLocation", "getAllCellInfo", "getSubscriberId",
                                 "getLine1Number", "getSimSerialNumber", "isNetworkRoaming" -> true;
                            default -> false;
                        };
                    case "Landroid/telephony/SubscriptionManager;" -> m.getName().equals("getActiveSubscriptionInfoList");
                    case "Landroid/net/wifi/WifiInfo;" -> m.getName().equals("getBSSID") || m.getName().equals("getSSID")
                        || (m.getName().equals("getIpAddress") && type.startsWith("Lio/appmetrica/"));
                    case "Landroid/net/wifi/WifiManager;" -> m.getName().equals("getScanResults");
                    case "Landroid/net/LinkProperties;" -> switch (m.getName()) {
                        case "getDnsServers", "getDomains", "getPrivateDnsServerName", "isPrivateDnsActive" -> true;
                        default -> false;
                    };
                    case "Landroid/net/NetworkCapabilities;" -> prev instanceof NarrowLiteralInstruction c &&
                        prev instanceof OneRegisterInstruction v && i instanceof FiveRegisterInstruction call &&
                        v.getRegisterA() == call.getRegisterD() &&
                        ((m.getName().equals("hasTransport") && c.getNarrowLiteral() == 4) ||
                         (m.getName().equals("hasCapability") && c.getNarrowLiteral() == 15));
                    default -> false;
                };
                if (sensitive) throw new AssertionError(method + " still reads " + m);
            }
            prev = i;
        }
        String id = type + "->" + method.getName();
        if (!pending.contains(id)) return;
        var code = new ArrayList<Instruction>();
        method.getImplementation().getInstructions().forEach(code::add);
        var refs = code.stream().map(VerifyMusic::ref).toList();
        if (type.contains("/data/network/")) {
            check(refs.contains("/tmgrdfrend/checkvpn") && refs.get(0).equals("Ljava/io/IOException;") &&
                code.get(2).getOpcode() == THROW, id);
        } else if (type.contains("/internal/common/")) {
            check(refs.get(0).contains("->FALSE:") && code.get(1).getOpcode() == RETURN_OBJECT, id);
        } else if (type.contains("/usecase/vpn/")) {
            int key = refs.indexOf("vpn_status");
            check(key > 0 && code.get(key + 4).getOpcode() == NOP, id);
        } else if (type.contains("/appsflyer/")) {
            check(refs.contains("tun0") && code.get(0) instanceof NarrowLiteralInstruction v &&
                v.getNarrowLiteral() == 0 && code.get(1).getOpcode() == RETURN, id);
        } else if (type.contains("/appmetrica/")) {
            if (!method.getParameterTypes().get(0).toString().equals("Landroid/net/ConnectivityManager;")) return;
            check(refs.get(0).contains("->UNDEFINED:") && code.get(1).getOpcode() == RETURN_OBJECT, id);
        } else if (type.equals("Lcqn;")) {
            check(refs.contains("Failed to start MOB") && code.get(0).getOpcode() == RETURN_VOID, id);
        } else {
            check(code.get(6) instanceof NarrowLiteralInstruction v && v.getNarrowLiteral() == 4 &&
                code.get(9).getOpcode() == NOP && refs.get(14).contains("->add("), id);
        }
        pending.remove(id);
    }

    static void verify(File file) throws Exception {
        boolean december;
        try (var apk = ApkModule.loadApkFile(file)) {
            var manifest = apk.getAndroidManifest();
            december = manifest.getVersionCode() == 24026621;
            check(december || manifest.getVersionCode() == 24026571, "Unexpected build code");
            var root = manifest.getManifestElement();
            verifyManifest(root);
            var permissions = names(root, "uses-permission");
            permissions.addAll(names(root, "uses-permission-sdk-23"));
            check(!permissions.contains("android.permission.DETECT_SCREEN_CAPTURE"),
                "Screenshot permission still present");
            check(permissions.contains("com.yandex.permission.READ_CREDENTIALS"), "Permission request missing");
            check(!names(root, "permission").contains("com.yandex.permission.READ_CREDENTIALS"), "Duplicate declaration");
            check(Collections.disjoint(permissions, Set.of("com.google.android.gms.permission.AD_ID",
                "android.permission.ACCESS_ADSERVICES_ATTRIBUTION", "android.permission.ACCESS_ADSERVICES_AD_ID",
                "android.permission.ACCESS_ADSERVICES_TOPICS")), "Advertising permissions");
            var account = apk.getTableBlock().getEntries("ru.yandex.music", "string", "passport_account_type");
            check(account.hasNext(), "Missing Passport account");
            while (account.hasNext())
                check("com.yandex.passport.musiccleanup.sso".equals(account.next().getValueAsString()), "SSO");
            System.out.println(file.getName() + " " + manifest.getVersionName() + " API " + manifest.getMinSdkVersion());
        }

        var dex = DexFileFactory.loadDexContainer(file, Opcodes.getDefault());
        String mapper = december ? "Lks10;->a" : "Llvu;->a";
        String autoplay = december ? "Lp93;->a" : "La13;->a";
        String fallback = december ? "Lv7j;->t" : "Lyyo;->invokeSuspend";
        String render = december ? "Lckv;->m" : "Lqsn;->p";
        String tabs = december ? "Lcom/yandex/music/design/components/bottomtabs/MusicBottomTabsView;->x" : "Lzvk;->x";
        String tabFlow = december ? "Ljkl;->emit" : "Lp3k;->emit";
        String bridge = december ? "Ldc80;->invoke" : "Ldg00;->invoke";
        String activation = "Lio/appmetrica/analytics/screenshot/internal/ScreenshotClientModuleEntryPoint;->onActivated";
        String update = "Lio/appmetrica/analytics/screenshot/impl/V;->a";
        String prefetch = december ? "Lmzv;->g" : "Lcom/yandex/plus/home/api/prefetch/k;->h";
        String lookup = december ? "Lmzv;->f" : "Lcom/yandex/plus/home/api/prefetch/k;->g";
        boolean enabled = Boolean.getBoolean("plusPrefetch");
        var listeners = new HashSet<>(december ? List.of("Lnps;", "Lfb;", "Lp730;", "Lh2z;")
            : List.of("Ly5o;", "Lpb;", "Ly3w;", "Lids;"));
        listeners.add("Lio/appmetrica/analytics/screenshot/impl/c;");
        String mainCreate = "Lru/yandex/music/main/MainScreenActivity;->onCreate";
        var required = new HashSet<>(List.of(mainCreate, "Lru/yandex/music/cards/CardsActivity;->onCreate",
            mapper, autoplay, fallback, render, tabs, tabFlow,
            bridge, activation, update, prefetch, lookup,
            "Lru/yandex/video/m3/ott/data/dto/VhVideoData;->getShouldUseOttTracking",
            december ? "Lr1b;-><init>" : "Lmm9;-><init>",
            december ? "Ldc7;-><init>" : "Lmj6;-><init>",
            december ? "Lyc90;->y" : "Lkz7;->M",
            december ? "Lcpj;->export" : "Lb4h;->b",
            december ? "Lqo9;->l" : "Lmj8;->c",
            december ? "Lbky;->E" : "Le72;->B"));
        String announcements = december ? "Lok30;->a" : "Ludw;->a";
        String favorite = december ? "Ly20;->invokeSuspend" : "Lbz5;->invokeSuspend";
        String launch = december ? "Lmv10;->b" : "Ldyu;->b";
        String playback = december ? "Lqwm;->f" : "Ldbr;->c";
        String media = "Landroidx/media3/session/MediaNotificationManager;->h";
        String login = december ? "Lhpe;->invokeSuspend" : "Le6c;->invokeSuspend";
        String coldStart = december ? "Lila;->invokeSuspend" : "Ln99;->invokeSuspend";
        String url = "Lru/yandex/music/url/ui/UrlActivity;->";
        String attribution = url + (december ? "D" : "C");
        String featured = december ? "Lesf;->a" : "Lyvd;->a";
        required.addAll(List.of(announcements, favorite, launch, playback, media, login, coldStart,
            url + "onCreate", attribution, featured));
        int appsFlyer = 0, push = 0, configs = 0;
        var owners = new HashSet<String>();
        for (var id : required) owners.add(id.substring(0, id.indexOf("->")));
        var network = new HashSet<>(List.of(
            "Lcom/yandex/passport/data/network/" + (december ? "d1;->r" : "y0;->m"),
            "Lcom/yandex/passport/internal/common/" + (december ? "j;" : "k;") + "->b",
            "Lcom/yandex/passport/internal/usecase/vpn/f;->" + (december ? "b" : "d"),
            "Lcom/appsflyer/internal/AFi1tSDK;->AFAdRevenueData", "Lio/appmetrica/analytics/impl/dh;->a",
            december ? "Lkda;-><init>" : "Lk39;-><init>"));
        if (december) network.add("Lcqn;->a");
        for (String entry : dex.getDexEntryNames()) {
            for (var cls : dex.getEntry(entry).getDexFile().getClasses()) {
                String type = cls.getType();
                boolean af = "Lcom/appsflyer/AppsFlyerLib;".equals(cls.getSuperclass());
                boolean tracker = type.equals("Lcom/yandex/metrica/push/YandexMetricaPushTracker;");
                boolean listener = listeners.remove(type);
                boolean config = type.equals("Lio/appmetrica/analytics/AppMetricaConfig;") ||
                    type.equals("Lio/appmetrica/analytics/ReporterConfig;");
                boolean inspect = listener || af || tracker || owners.contains(type);
                for (var method : cls.getMethods()) {
                    if (method.getImplementation() == null) continue;
                    verifyNetwork(method, network);
                    if (config) configs += verifyConfig(method);
                    if (!inspect) continue;
                    String name = method.getName(), id = type + "->" + name;
                    if (listener) {
                        for (var instruction : method.getImplementation().getInstructions())
                            check(!ref(instruction).contains("registerScreenCaptureCallback("), id);
                    }
                    if (af && Set.of("start", "init", "logEvent").contains(name)) {
                        var first = method.getImplementation().getInstructions().iterator().next();
                        check(first.getOpcode() == (name.equals("init") ? RETURN_OBJECT : RETURN_VOID), id);
                        appsFlyer++;
                    }
                    if (tracker && name.startsWith("report") && method.getReturnType().equals("V")) {
                        check(method.getImplementation().getInstructions().iterator().next().getOpcode() == RETURN_VOID, id);
                        push++;
                    }
                    if (id.equals(attribution) && !method.getReturnType().equals("Ljava/lang/Object;")) continue;
                    if (!required.remove(id)) continue;
                    var code = new ArrayList<Instruction>();
                    method.getImplementation().getInstructions().forEach(code::add);
                    var refs = code.stream().map(VerifyMusic::ref).toList();
                    if (id.equals(login) || id.equals(coldStart) || id.startsWith(url)) {
                        check(refs.stream().noneMatch(r -> r.startsWith("Lcom/appsflyer/AppsFlyerLib;->")), id);
                        if (id.equals(login)) check(refs.contains("auto_login") && !refs.contains("AF_Login"), id);
                        continue;
                    }
                    if (id.equals(announcements)) {
                        // Only the six promo ordinals. Exclude GDPR (4) and Favorite Artists (10).
                        check(refs.get(0).equals("Ljava/lang/Enum;->ordinal()I") &&
                            code.get(2) instanceof NarrowLiteralInstruction mask && mask.getNarrowLiteral() == 0xb86 &&
                            code.get(3).getOpcode() == USHR_INT_2ADDR && code.get(4).getOpcode() == AND_INT_LIT8 &&
                            code.get(5).getOpcode() == IF_EQZ && code.get(7).getOpcode() == RETURN, id);
                        continue;
                    }
                    if (id.equals(favorite)) {
                        int gate = refs.indexOf(december ? "Lmk30;->g:Lmk30;" : "Lsdw;->g:Lsdw;");
                        check(gate >= 0 && code.get(gate + 3).getOpcode() == IF_EQZ &&
                            (Boolean.getBoolean("showFavoriteArtists") ? code.get(gate + 2).getOpcode() == MOVE_RESULT :
                                code.get(gate + 2) instanceof NarrowLiteralInstruction v && v.getNarrowLiteral() == 0), id);
                        continue;
                    }
                    if (id.equals(launch)) {
                        check(code.get(0).getOpcode() == RETURN_VOID, id);
                        continue;
                    }
                    if (id.equals(featured)) {
                        check(refs.get(0).equals(type + "->g:Ljava/lang/String;") &&
                            refs.get(2).equals("Ljava/lang/String;->isEmpty()Z") &&
                            code.get(6).getOpcode() == RETURN_OBJECT, id);
                        continue;
                    }
                    if (id.equals(playback)) {
                        int gate = refs.indexOf("Ljava/lang/Boolean;->booleanValue()Z");
                        check(gate >= 0 && code.get(gate + 1) instanceof NarrowLiteralInstruction v &&
                            v.getNarrowLiteral() == 0 && code.get(gate + 2).getOpcode() == IF_NEZ &&
                            refs.contains("onPlaybackResumption("), id);
                        continue;
                    }
                    if (id.equals(media)) {
                        int ready = refs.indexOf(december ? "Latm;->f0()Z" : "Lxqj;->g0()Z");
                        check(ready >= 4 && code.get(ready - 4).getOpcode() == IF_NEZ &&
                            code.get(ready - 1).getOpcode() == IF_EQZ && code.get(ready + 2).getOpcode() == IF_EQZ &&
                            refs.contains("Landroid/app/NotificationManager;->cancel(Ljava/lang/String;I)V"), id);
                        continue;
                    }
                    if (id.equals(mainCreate)) {
                        int gate = refs.indexOf(december ? "Lok30;->a(Lmk30;)Z" : "Ludw;->a(Lsdw;)Z");
                        int branch = gate + (december ? 2 : 3);
                        int screen = refs.indexOf("Lru/yandex/music/gdpr/GdprScreenActivity;");
                        check(gate > 0 && refs.get(gate - 1).equals(december ? "Lmk30;->c:Lmk30;" : "Lsdw;->c:Lsdw;") &&
                            code.get(branch).getOpcode() == (Boolean.getBoolean("showCookieScreen") ? IF_NEZ : NOP) &&
                            code.get(branch + 1).getOpcode() == MOVE && code.get(branch + 2).getOpcode() == GOTO &&
                            screen > branch && code.get(screen - 2).getOpcode() == IF_EQZ &&
                            ((TwoRegisterInstruction) code.get(branch + 1)).getRegisterA() ==
                                ((OneRegisterInstruction) code.get(screen - 2)).getRegisterA() &&
                            refs.contains("com.yandex.passport.ACTION_LOGIN_RESULT"), "Cookie gate and login route");
                        continue;
                    }
                    if (id.equals(activation) || id.equals(update)) {
                        check(code.get(0).getOpcode() == RETURN_VOID, id);
                        continue;
                    }
                    if (id.equals(bridge)) {
                        int permission = refs.indexOf("android.permission.DETECT_SCREEN_CAPTURE");
                        check(permission >= 6 && code.get(permission - 6).getOpcode() == NOP &&
                            code.get(permission - 5).getOpcode() == GOTO, id);
                        continue;
                    }
                    if (id.equals(prefetch) || id.equals(lookup)) {
                        int flag = refs.indexOf(december ? "Ll3v;->l:Lpqf;" :
                            "Lcom/yandex/plus/home/featureflags/f;->l:Lcom/yandex/plus/core/featureflags/i;");
                        check(flag >= 0, id);
                        var result = code.get(flag + 2);
                        check(enabled ? result instanceof NarrowLiteralInstruction value && value.getNarrowLiteral() == 1
                            : result.getOpcode() == MOVE_RESULT, "Plus flag " + id);
                        if (id.equals(lookup)) {
                            int saved = refs.indexOf(december ? "Lezv;" : "Lcom/yandex/plus/home/api/prefetch/c;");
                            check(enabled ? saved >= 2 && code.get(saved).getOpcode() == INSTANCE_OF &&
                                refs.get(saved - 2).equals("Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;") &&
                                code.get(saved + 2).getOpcode() == IF_NEZ :
                                refs.contains("Ljava/util/Set;->contains(Ljava/lang/Object;)Z"), "Plus file lookup");
                        }
                        continue;
                    }
                    if (id.equals(mapper)) {
                        check(refs.get(0).equals(type + "->a:Ljava/lang/String;") &&
                            refs.contains(type + "->j:Ljava/lang/String;"), "Special DTO must load normally");
                        continue;
                    }
                    if (id.equals(render)) {
                        check(refs.get(1).equals((december ? "Lrs10;" : "Lsvu;") + "->l:Ljava/lang/String;") &&
                            code.get(2).getOpcode() == IF_EQZ && refs.get(3).equals("Ljava/lang/String;->isEmpty()Z") &&
                            code.get(5).getOpcode() == IF_NEZ && code.get(6).getOpcode() == RETURN_VOID, id);
                        for (int branch : new int[]{2, 5}) {
                            int offset = code.subList(branch, 7).stream().mapToInt(Instruction::getCodeUnits).sum();
                            check(((OffsetInstruction) code.get(branch)).getCodeOffset() == offset, "Normal card must render");
                        }
                        continue;
                    }
                    if (id.equals(tabs) || id.equals(tabFlow)) {
                        int gates = 0;
                        for (int i = 3; i < code.size(); i++) {
                            if (refs.get(i).equals(december ? "Lpo4;->i:Lpo4;" : "La74;->i:La74;") &&
                                refs.get(i - 3).equals(december ? "Le8a;->e()Z" : "Liy8;->a()Z") &&
                                code.get(i - 2).getOpcode() == MOVE_RESULT && code.get(i - 1).getOpcode() == IF_EQZ) gates++;
                        }
                        check(gates == (id.equals(tabs) ? 1 : 2), "Original Concerts checks in " + id);
                        continue;
                    }
                    if (id.equals(autoplay)) {
                        int wait = refs.indexOf("waiting for music-launch anchor processing to finish");
                        check(wait >= 2 && code.get(wait - 2) instanceof NarrowLiteralInstruction zero &&
                            zero.getNarrowLiteral() == 0 && code.get(wait - 1).getOpcode() == IF_EQZ &&
                            refs.contains("waiting for screens to close"), "Autoplay launch wait");
                        continue;
                    }
                    if (id.equals(fallback)) {
                        int start = refs.indexOf(december ? "Lv7x;->b()J" : "Lapq;->b()J");
                        int delay = start + (december ? 8 : 7);
                        check(start >= 0 && code.get(start + 4) instanceof WideLiteralInstruction limit &&
                            limit.getWideLiteral() == 750 && refs.get(start + 5).equals("Ljava/lang/Math;->min(JJ)J") &&
                            code.get(start + 6).getOpcode() == MOVE_RESULT_WIDE &&
                            refs.get(delay).startsWith(december ? "Lk59;->Q(J" : "Lao0;->t(J") &&
                            refs.get(delay + 8).startsWith(december ? "Ld8x;->b(" : "Lipq;->c("), "Queue fallback");
                        continue;
                    }
                    switch (name) {
                        case "onCreate" -> check(code.get(0).getOpcode() == INVOKE_SUPER &&
                            ref(code.get(1)).endsWith("->finish()V") && code.get(2).getOpcode() == RETURN_VOID, id);
                        case "l", "c", "E", "B", "getShouldUseOttTracking" -> check(code.get(0) instanceof NarrowLiteralInstruction v &&
                            v.getNarrowLiteral() == 0 && code.get(1).getOpcode() ==
                              (method.getReturnType().equals("Z") ? RETURN : RETURN_OBJECT), id);
                        case "export", "b" -> check(code.get(december ? 6 : 5) instanceof NarrowLiteralInstruction v &&
                            v.getNarrowLiteral() == 1, id);
                        default -> {
                            if (ref(code.get(0)).equals("androidDisablePlaqueNotification")) {
                                check(ref(code.get(3)).contains("->TRUE:"), id);
                            } else {
                                int skipped = 0;
                                for (int i = 0; i < code.size(); i++) {
                                    String anchor = ref(code.get(i));
                                    if (!anchor.startsWith("music-")) continue;
                                    int call = i + (code.get(i + 1).getOpcode() == CONST_4 ? 2 : 1);
                                    if (anchor.equals("music-deeplink")) check(code.get(call).getOpcode() == INVOKE_STATIC, id);
                                    else {
                                        check(code.get(call).getOpcode() == NOP, id + " " + anchor);
                                        skipped++;
                                    }
                                }
                                check(skipped == 11, id);
                            }
                        }
                    }
                }
            }
        }
        check(network.isEmpty(), "Missing network checks " + network);
        check(configs == 4, "Expected four AppMetrica config constructors, got " + configs);
        check(required.isEmpty(), "Missing methods " + required);
        check(listeners.isEmpty(), "Missing listener classes " + listeners);
        check(appsFlyer == 6 && push == 54, "Unexpected tracker method counts " + appsFlyer + "/" + push);
    }

    public static void main(String[] args) throws Exception {
        for (String path : args) verify(new File(path));
    }
}
