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
            var permissions = names(root, "uses-permission");
            check(!permissions.contains("android.permission.DETECT_SCREEN_CAPTURE") &&
                !names(root, "uses-permission-sdk-23").contains("android.permission.DETECT_SCREEN_CAPTURE"),
                "Screenshot permission still present");
            check(permissions.contains("com.yandex.permission.READ_CREDENTIALS"), "Permission request missing");
            check(!names(root, "permission").contains("com.yandex.permission.READ_CREDENTIALS"), "Duplicate declaration");
            check(Collections.disjoint(permissions, Set.of("com.google.android.gms.permission.AD_ID",
                "android.permission.ACCESS_ADSERVICES_ATTRIBUTION")), "Advertising permissions");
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
        int appsFlyer = 0, push = 0;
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
                boolean inspect = listener || af || tracker || required.stream().anyMatch(k -> k.startsWith(type + "->"));
                for (var method : cls.getMethods()) {
                    if (method.getImplementation() == null) continue;
                    verifyNetwork(method, network);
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
                    if (!required.remove(id)) continue;
                    var code = new ArrayList<Instruction>();
                    method.getImplementation().getInstructions().forEach(code::add);
                    var refs = code.stream().map(VerifyMusic::ref).toList();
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
        check(required.isEmpty(), "Missing methods " + required);
        check(listeners.isEmpty(), "Missing listener classes " + listeners);
        check(appsFlyer == 6 && push == 54, "Unexpected tracker method counts " + appsFlyer + "/" + push);
    }

    public static void main(String[] args) throws Exception {
        for (String path : args) verify(new File(path));
    }
}
