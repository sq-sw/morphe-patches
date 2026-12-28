import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.reandroid.apk.ApkModule;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.chunk.xml.ResXmlDocument;
import java.io.File;
import java.util.*;
import java.util.zip.ZipFile;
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

    static void manifest(ApkModule apk) {
        String push = "io.appmetrica.analytics.push.internal.";
        var keep = new HashSet<>(List.of(push + "service.PushJobService", push + "service.PushService",
            push + "receiver.AppMetricaPushBroadcastReceiver", push + "receiver.TtlBroadcastReceiver",
            push + "activity.AppMetricaPushDummyActivity"));
        var flags = new HashMap<>(Map.of("firebase_analytics_collection_deactivated", true,
            "firebase_crashlytics_collection_enabled", false, "firebase_performance_collection_enabled", false));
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
        boolean latest;
        try (var apk = ApkModule.loadApkFile(file)) {
            var m = apk.getAndroidManifest();
            var id = m.getPackageName();
            check("com.swiftsoft.anixartd".equals(id), id);
            latest = "11.3".equals(m.getVersionName());
            check((latest || "11.2".equals(m.getVersionName())) &&
                m.getVersionCode() == (latest ? 26122809 : 26122510), id);
            manifest(apk);
        }
        verifyAdLayouts(file, latest ? 0x7f0a04fe : 0x7f0a04f6);
        var required = new HashMap<String, String>();
        String sdk = "Lio/appmetrica/analytics/";
        String entry = sdk + "screenshot/internal/ScreenshotClientModuleEntryPoint";
        required.put(entry + ";->onActivated", "void");
        required.put(entry + "$configUpdateListener$1;->onServiceConfigUpdated", "void");
        String prefix = "Lcom/swiftsoft/anixartd/";
        for (String name : latest ? List.of("l1IIII11l1", "lIllIIIIII", "ll1IllIIIl") : List.of("IlIIIll1I1", "IlllIIIl", "l1Il1l1ll"))
            required.put(prefix + "ui/fragment/main/episodes/EpisodesFragment;->" + name, "void");
        required.put(prefix + "ui/activity/ad/TvAdLoader;->" + (latest ? "III1l1111l" : "II111111lI"), "void");
        required.put(prefix + "network/response/config/TogglesResponse;->getSponsorshipPromotion", "zero");
        required.put(prefix + "network/response/config/TogglesResponse;->getKodikIframeAd", "zero");
        required.put(prefix + "repository/ArticleRepository;->" + (latest ? "l1ll1Il1" : "IIl11lIlI"), "article");
        required.put(prefix + "App;->onCreate", "trail");
        required.put(prefix + "databinding/ActivityMainBinding;-><init>", "container");
        required.put(prefix + "utils/ui/DisplayCompat;->" + (latest ? "IIIIllIII1" : "I11ll1IlIl"), "restore");
        required.put(prefix + "utils/ui/ViewportSizeCalculator;->" + (latest ? "I11I1I1Il1" : "lII1l1llI1"), "restore");
        required.put(prefix + "ui/fragment/main/preference/AdPreferenceFragment;->" +
            (latest ? "III1ll11ll" : "II1III1lI"), "preference");
        String bannerGate = latest ? "I11l11lll1" : "I11Il1lI11";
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
                            check(!call.getName().endsWith("registerScreenCaptureCallback"), key);
                        }
                        if (ins.getOpcode() == IPUT_OBJECT && (type.equals(sdk + "AppMetricaConfig;") ||
                            type.equals(sdk + "ReporterConfig;")) && ref(ins).contains("->dataSendingEnabled:")) {
                            check(ref(prev).contains("->FALSE:") && ((OneRegisterInstruction)prev).getRegisterA() ==
                                ((TwoRegisterInstruction)ins).getRegisterA(), key);
                            configs++;
                        }
                        if (type.equals(prefix + "ui/activity/MainActivity;") &&
                            ref(prev).endsWith("MainPresenter;->" + bannerGate + "()Z")) {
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
                        case "zero" -> literal(code.get(0), 0) && code.get(1).getOpcode() == RETURN;
                        case "article" -> refs.get(7).contains("ObservableEmpty;->") && refs.stream().noneMatch(s -> s.contains("ArticleApi;->hits"));
                        case "trail" -> refs.stream().noneMatch(s -> s.contains("ScreenTrail;")) &&
                            refs.stream().anyMatch(s -> s.contains("AppMetricaPush;->activate"));
                        case "restore" -> code.get(0).getOpcode() == RETURN_VOID &&
                            refs.contains("Landroid/view/ViewGroup;->addView(Landroid/view/View;)V");
                        case "container" -> {
                            int params = method.getImplementation().getRegisterCount() - method.getParameterTypes().size() - 1;
                            yield detachedBanner(code, refs, params + 8);
                        }
                        case "preference" -> lockedBannerSetting(code, refs);
                        default -> false;
                    }, key);
                }
            }
        }
        check(required.isEmpty(), "Missing " + required);
        check(push == 54 && api > 0 && configs == 3, "Analytics " + push + "/" + api + "/" + configs);
        check(events == 6 && banners == 3, "Anixart events/banners " + events + "/" + banners);
        System.out.println("Verified manifest and DEX in " + file.getName());
    }

    static void verifyAdLayouts(File file, int containerId) throws Exception {
        try (ZipFile zip = new ZipFile(file)) {
            for (String name : List.of("v9", "58", "bH")) {
                var doc = new ResXmlDocument();
                try (var stream = zip.getInputStream(zip.getEntry("res/" + name + ".xml"))) {
                    doc.readBytes(stream);
                }
                var views = doc.getDocumentElement().recursiveElements();
                int found = 0;
                while (views.hasNext()) {
                    var view = (ResXmlElement) views.next();
                    var id = view.searchAttributeByResourceId(0x010100d0);
                    if (id == null || id.getData() != 0x7f0a0051) continue;
                    var slot = view.getParentElement();
                    check(slot.searchAttributeByResourceId(0x010100d0).getData() == containerId, name + " ad slot");
                    check(view.searchAttributeByResourceId(0x0101014f) == null, name + " ad label");
                    check(slot.searchAttributeByResourceId(0x010100dc).getData() == 2, name + " slot visibility");
                    check(slot.searchAttributeByResourceId(0x010100f5).getData() == 1, name + " zero slot height");
                    found++;
                }
                check(found == 1, name + " ad views");
            }
        }
    }

    static boolean detachedBanner(List<Instruction> code, List<String> refs, int slot) {
        int visibility = refs.indexOf("Landroid/view/View;->setVisibility(I)V");
        if (visibility <= 0 || !literal(code.get(visibility - 1), 8) ||
            !(code.get(visibility) instanceof FiveRegisterInstruction hide) || hide.getRegisterC() != slot ||
            !refs.get(visibility + 1).equals("Landroid/view/View;->getParent()Landroid/view/ViewParent;") ||
            !(code.get(visibility + 1) instanceof FiveRegisterInstruction getParent) || getParent.getRegisterC() != slot ||
            code.get(visibility + 2).getOpcode() != MOVE_RESULT_OBJECT ||
            !(code.get(visibility + 2) instanceof OneRegisterInstruction parent) ||
            !(code.get(visibility + 3) instanceof OffsetInstruction skip) || code.get(visibility + 3).getOpcode() != IF_EQZ ||
            !refs.get(visibility + 4).equals("Landroid/view/ViewGroup;") ||
            !refs.get(visibility + 5).equals("Landroid/view/ViewGroup;->removeView(Landroid/view/View;)V") ||
            !(code.get(visibility + 5) instanceof FiveRegisterInstruction remove)) return false;
        return remove.getRegisterC() == parent.getRegisterA() && remove.getRegisterD() == slot &&
            skip.getCodeOffset() == code.subList(visibility + 3, visibility + 6).stream()
                .mapToInt(Instruction::getCodeUnits).sum() && code.get(code.size() - 1).getOpcode() == RETURN_VOID;
    }

    static boolean lockedBannerSetting(List<Instruction> code, List<String> refs) {
        int key = refs.indexOf("ad_banner"), end = refs.indexOf("ad_web_player");
        if (key < 0 || end <= key || !(code.get(key + 2) instanceof OneRegisterInstruction banner)) return false;
        int checkState = -1;
        for (int i = key + 3; i < end; i++) {
            if (refs.get(i).startsWith("Landroidx/preference/TwoStatePreference;->") &&
                code.get(i) instanceof FiveRegisterInstruction call && call.getRegisterC() == banner.getRegisterA())
                checkState = i;
        }
        if (checkState < 0 || !refs.get(checkState + 1).startsWith("Landroidx/preference/Preference;->") ||
            !(code.get(checkState + 1) instanceof FiveRegisterInstruction disabled)) return false;
        var checked = (FiveRegisterInstruction) code.get(checkState);
        if (disabled.getRegisterC() != checked.getRegisterC() || disabled.getRegisterD() != checked.getRegisterD())
            return false;
        for (int i = checkState - 1; i > key; i--) {
            if (code.get(i) instanceof OneRegisterInstruction source && source.getRegisterA() == disabled.getRegisterD())
                return literal(code.get(i), 0) && refs.subList(checkState + 2, end)
                    .contains("Нижний баннер отключён патчем Morphe.");
        }
        return false;
    }

    public static void main(String[] args) throws Exception {
        for (String path : args) verify(new File(path));
    }
}
