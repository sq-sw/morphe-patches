import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.reandroid.apk.ApkModule;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import java.io.File;
import java.util.*;

import static com.android.tools.smali.dexlib2.Opcode.*;

// Independent readback of the rebuilt APK. Run with the default patch selection.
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

    static void verify(File file) throws Exception {
        boolean december;
        try (var apk = ApkModule.loadApkFile(file)) {
            var manifest = apk.getAndroidManifest();
            december = manifest.getVersionCode() == 24026621;
            check(december || manifest.getVersionCode() == 24026571, "Unexpected build code");
            var root = manifest.getManifestElement();
            var permissions = names(root, "uses-permission");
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
        var required = new HashSet<>(List.of("Lru/yandex/music/cards/CardsActivity;->onCreate",
            "Lru/yandex/video/m3/ott/data/dto/VhVideoData;->getShouldUseOttTracking",
            december ? "Lr1b;-><init>" : "Lmm9;-><init>",
            december ? "Ldc7;-><init>" : "Lmj6;-><init>",
            december ? "Lyc90;->y" : "Lkz7;->M",
            december ? "Lcpj;->export" : "Lb4h;->b",
            december ? "Lqo9;->l" : "Lmj8;->c",
            december ? "Lbky;->E" : "Le72;->B"));
        int appsFlyer = 0, push = 0;
        for (String entry : dex.getDexEntryNames()) {
            for (var cls : dex.getEntry(entry).getDexFile().getClasses()) {
                String type = cls.getType();
                boolean af = "Lcom/appsflyer/AppsFlyerLib;".equals(cls.getSuperclass());
                boolean tracker = type.equals("Lcom/yandex/metrica/push/YandexMetricaPushTracker;");
                if (!af && !tracker && required.stream().noneMatch(k -> k.startsWith(type + "->"))) continue;
                for (var method : cls.getMethods()) {
                    String name = method.getName(), id = type + "->" + name;
                    if (method.getImplementation() == null) continue;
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
        check(required.isEmpty(), "Missing methods " + required);
        check(appsFlyer == 6 && push == 54, "Unexpected tracker method counts " + appsFlyer + "/" + push);
    }

    public static void main(String[] args) throws Exception {
        for (String path : args) verify(new File(path));
    }
}
