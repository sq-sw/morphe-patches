import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.reandroid.apk.ApkModule;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import java.io.File;
import java.util.*;
import static com.android.tools.smali.dexlib2.Opcode.*;

class VerifyApps {
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static String ref(Instruction i) {
        return i instanceof ReferenceInstruction r ? r.getReference().toString() : "";
    }

    static boolean literal(Instruction i, int value) {
        return i instanceof NarrowLiteralInstruction c && c.getNarrowLiteral() == value;
    }

    static void manifest(ApkModule apk, String id, boolean mail, boolean ani) {
        String push = "io.appmetrica.analytics.push.internal.";
        var keep = new HashSet<>(List.of(push + "service.PushJobService", push + "service.PushService",
            push + "receiver.AppMetricaPushBroadcastReceiver", push + "receiver.TtlBroadcastReceiver",
            push + "activity.AppMetricaPushDummyActivity"));
        if (!ani) {
            keep.add("com.yandex.permission.READ_CREDENTIALS");
            var strings = apk.getTableBlock().getEntries(id, "string", "passport_account_type");
            check(strings.hasNext() && strings.next().getValueAsString().equals("com.yandex.passport." +
                (mail ? "mail" : "weather") + "cleanup.sso"), "SSO type");
        }
        var flags = new HashMap<>(Map.of("firebase_analytics_collection_deactivated", true,
            "firebase_crashlytics_collection_enabled", false, "firebase_performance_collection_enabled", false));
        if (mail) flags.put("io.sentry.enabled", false);
        boolean ads = false;
        var elements = apk.getAndroidManifest().getManifestElement().recursiveElements();
        while (elements.hasNext()) {
            var el = (ResXmlElement) elements.next();
            var attr = el.searchAttributeByResourceId(0x01010003);
            if (attr == null || attr.getValueAsString() == null) continue;
            String name = attr.getValueAsString();
            check(!name.startsWith("io.appmetrica.analytics.internal.") && !name.endsWith("PushNotificationStatusChangeHandler")
                && !name.endsWith(".AD_ID") && !name.contains("ACCESS_ADSERVICES_") && !name.endsWith("DETECT_SCREEN_CAPTURE")
                && !name.equals("com.yandex.android.advid.IDENTIFIER_SERVICE"), name);
            check(!el.getName().equals("permission") || !name.equals("com.yandex.permission.READ_CREDENTIALS"), name);
            if (keep.remove(name)) {
                var enabled = el.searchAttributeByName("enabled");
                check(enabled == null || enabled.getValueAsBoolean(), name);
            }
            if (name.endsWith(".YandexAdsInitializeProvider")) {
                ads = true;
                check(!el.searchAttributeByName("enabled").getValueAsBoolean(), name);
            }
            if (flags.containsKey(name))
                check(el.searchAttributeByName("value").getValueAsBoolean() == flags.remove(name), name);
        }
        check(ads && keep.isEmpty() && flags.isEmpty(), "Manifest " + keep + " " + flags);
    }

    static void verify(File file) throws Exception {
        boolean mail, ani;
        try (var apk = ApkModule.loadApkFile(file)) {
            var m = apk.getAndroidManifest();
            var id = m.getPackageName();
            mail = "ru.yandex.mail".equals(id);
            ani = "com.swiftsoft.anixartd".equals(id);
            check(ani || mail || "ru.yandex.weatherplugin".equals(id), id);
            check(m.getVersionCode() == (ani ? 26122510 : mail ? 129350 : 260120031), id);
            manifest(apk, id, mail, ani);
        }
        var required = new HashMap<String, String>();
        String sdk = "Lio/appmetrica/analytics/";
        String entry = sdk + "screenshot/internal/ScreenshotClientModuleEntryPoint";
        required.put(entry + ";->onActivated", "void");
        required.put(entry + "$configUpdateListener$1;->onServiceConfigUpdated", "void");
        String prefix = "Lcom/swiftsoft/anixartd/";
        if (!ani) {
            String passport = "Lcom/yandex/passport/";
            required.put(passport + (mail ? "data/network/f1;->c" : "data/network/v;->r"), "throw");
            required.put(passport + (mail ? "internal/common/f;->b" : "internal/common/l;->c"), "false");
            required.put(passport + (mail ? "internal/usecase/vpn/b;->c" : "internal/usecase/vpn/d;->d"), "status");
        }
        if (mail) {
            String ads = "Lcom/yandex/mail/ads/";
            required.put(ads + "availability/usecase/b;->b", "false");
            required.put(ads + "availability/usecase/IsAdEnabledUseCase$getIsAdEnabledFlow$1;->invokeSuspend", "false");
            required.put(ads + "b;->b", "zero");
        } else if (ani) {
            for (String name : List.of("IlIIIll1I1", "IlllIIIl", "l1Il1l1ll"))
                required.put(prefix + "ui/fragment/main/episodes/EpisodesFragment;->" + name, "void");
            required.put(prefix + "ui/activity/ad/TvAdLoader;->II111111lI", "void");
            required.put(prefix + "network/response/config/TogglesResponse;->getSponsorshipPromotion", "zero");
            required.put(prefix + "network/response/config/TogglesResponse;->getKodikIframeAd", "zero");
            required.put(prefix + "repository/ArticleRepository;->IIl11lIlI", "article");
            required.put(prefix + "App;->onCreate", "trail");
        } else {
            required.put("Lgv;-><init>", "flags");
            required.put("Lup;->a", "unit");
            required.put("Lhmg;->b", "map");
            required.put("Lhwe;->d", "vpn");
        }
        int push = 0, events = 0, banners = 0, configs = 0, api = 0;
        var dex = DexFileFactory.loadDexContainer(file, Opcodes.getDefault());
        for (String name : dex.getDexEntryNames()) {
            for (var cls : dex.getEntry(name).getDexFile().getClasses()) {
                String type = cls.getType();
                for (var method : cls.getMethods()) {
                    if (method.getImplementation() == null) continue;
                    String key = type + "->" + method.getName();
                    var body = method.getImplementation().getInstructions();
                    if (method.getReturnType().equals("V") && method.getName().startsWith("report") &&
                        (type.equals(sdk + "push/AppMetricaPushTracker;") || type.equals(sdk + "AppMetrica;"))) {
                        check(body.iterator().next().getOpcode() == RETURN_VOID, key);
                        if (type.contains("/push/")) push++; else api++;
                    }
                    if (type.endsWith("/EpisodeTelemetryReporter;") && method.getReturnType().equals("V")
                        && !method.getName().startsWith("<")) {
                        check(body.iterator().next().getOpcode() == RETURN_VOID, key);
                        events++;
                    }
                    Instruction prev = null;
                    for (var ins : body) {
                        if (ins instanceof ReferenceInstruction r && r.getReference() instanceof MethodReference call) {
                            String owner = call.getDefiningClass(), fn = call.getName();
                            check(!fn.endsWith("registerScreenCaptureCallback"), key);
                            if (!ani) {
                                if (owner.equals("Landroid/telephony/TelephonyManager;"))
                                    check(!fn.startsWith("getSim") && !fn.startsWith("getNetworkOperator") &&
                                        !Set.of("getNetworkCountryIso", "getCellLocation", "getAllCellInfo").contains(fn), key + " " + fn);
                                if (owner.equals("Landroid/net/LinkProperties;"))
                                    check(!Set.of("getDnsServers", "getPrivateDnsServerName", "getDomains", "isPrivateDnsActive").contains(fn), key + " " + fn);
                                if (owner.startsWith("Landroid/net/wifi/"))
                                    check(!Set.of("getScanResults", "getSSID", "getBSSID", "getIpAddress").contains(fn), key + " " + fn);
                                if (owner.equals("Landroid/net/NetworkCapabilities;") && fn.equals("hasTransport") &&
                                    literal(prev, 4) && prev instanceof OneRegisterInstruction v && ins instanceof FiveRegisterInstruction invoke)
                                    check(v.getRegisterA() != invoke.getRegisterD(), key + " VPN");
                            }
                        }
                        if (ins.getOpcode() == IPUT_OBJECT && (type.equals(sdk + "AppMetricaConfig;") ||
                            type.equals(sdk + "ReporterConfig;")) && ref(ins).contains("->dataSendingEnabled:")) {
                            check(ref(prev).contains("->FALSE:") && ((OneRegisterInstruction)prev).getRegisterA() ==
                                ((TwoRegisterInstruction)ins).getRegisterA(), key);
                            configs++;
                        }
                        if (ani && type.equals(prefix + "ui/activity/MainActivity;") &&
                            ref(prev).endsWith("MainPresenter;->I11Il1lI11()Z")) {
                            check(literal(ins, 1), key);
                            banners++;
                        }
                        prev = ins;
                    }
                    String test = required.remove(key);
                    if (test == null) continue;
                    var code = new ArrayList<Instruction>();
                    body.forEach(code::add);
                    var refs = code.stream().map(VerifyApps::ref).toList();
                    check(switch (test) {
                        case "void" -> code.get(0).getOpcode() == RETURN_VOID;
                        case "false" -> refs.get(0).contains("->FALSE:") && code.get(1).getOpcode() == RETURN_OBJECT;
                        case "zero" -> literal(code.get(0), 0) && code.get(1).getOpcode() == RETURN;
                        case "unit" -> refs.get(0).equals("Lw0p;->a:Lw0p;") && code.get(1).getOpcode() == RETURN_OBJECT;
                        case "throw" -> refs.get(0).equals("Ljava/io/IOException;") && code.get(2).getOpcode() == THROW;
                        case "status" -> refs.contains("vpn_status") && code.get(refs.indexOf("vpn_status") + 4).getOpcode() == NOP;
                        case "article" -> refs.get(7).contains("ObservableEmpty;->") && refs.stream().noneMatch(s -> s.contains("ArticleApi;->hits"));
                        case "trail" -> refs.stream().noneMatch(s -> s.contains("ScreenTrail;")) &&
                            refs.stream().anyMatch(s -> s.contains("AppMetricaPush;->activate"));
                        case "flags" -> literal(code.get(refs.indexOf("Lgv;->e:Z") - 1), 0) && literal(code.get(refs.indexOf("Lgv;->f:Z") - 1), 0);
                        case "map" -> refs.get(refs.indexOf("hide_ads") - 4).contains("->TRUE:");
                        case "vpn" -> code.get(refs.indexOf("vpnEnabled") + 1).getOpcode() == NOP &&
                            code.get(refs.indexOf("vpnEnabled") - 33).getOpcode() == NOP;
                        default -> false;
                    }, key);
                }
            }
        }
        check(required.isEmpty(), "Missing " + required);
        check(push == 54 && api > 0 && configs == (ani ? 3 : 4), "Analytics " + push + "/" + api + "/" + configs);
        check(!ani || (events == 6 && banners == 3), "Anixart events/banners " + events + "/" + banners);
        System.out.println("Verified manifest and DEX in " + file.getName());
    }

    public static void main(String[] args) throws Exception {
        for (String path : args) verify(new File(path));
    }
}
