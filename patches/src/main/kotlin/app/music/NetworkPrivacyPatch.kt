package app.music

import app.shared.*
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.PatchException
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.Opcode

private const val passport = "Lcom/yandex/passport/"
private const val metrica = "Lio/appmetrica/analytics/"
private const val flyer = "Lcom/appsflyer/internal/"

private fun stopNetworkProbes(dec: Boolean) {
    val continuation = if (dec) "Lsr8;" else "Lin7;"
    val network = "${passport}data/network/"
    val owner = network + if (dec) "d1;" else "y0;"
    val params = network + if (dec) "z0;" else "u0;"
    val request = requireMethod(owner, if (dec) "r" else "m", "Ljava/lang/Object;", params, continuation)
    val caller = requireMethod(owner, if (dec) "v" else "q", "Ljava/io/Serializable;", params, continuation)
    val watcher = requireMethod("${passport}internal/common/" + if (dec) "j;" else "k;",
        "b", "Ljava/lang/Object;", if (dec) "${passport}internal/usecase/r;" else "Lu810;", continuation)
    val report = requireMethod("${passport}internal/usecase/vpn/f;", if (dec) "b" else "d",
        "Ljava/lang/Object;", "Ljava/lang/String;", "Lkotlin/coroutines/Continuation;")
    stopPassportProbe(request, caller, watcher, report)

    if (dec) {
        // Both lightweight and background starts enter this component, including on upgrades.
        val start = requireMethod("Lcqn;", "a", "V", "Z")
        if (start.implementation!!.instructions.none { it.stringReferenceOrNull() == "Failed to start MOB" })
            throw PatchException("Missing MOB initialization")
        start.addInstructions(0, "return-void")
    }
}

private fun limitTransports(dec: Boolean) {
    val owners = listOf("${passport}internal/sloth/e;", "${flyer}AFi1uSDK;", "${flyer}AFi1vSDK;",
        "Lru/kinopoisk/sdk/easylogin/internal/P6;") +
        if (dec) listOf("Lpf90;", "Lpx0;", "Lqpu;")
        else listOf("Lmf10;", "Lcom/yandex/plus/pay/ui/common/api/log/f;")
    limitVpnTransport(owners)
    val tun = requireMethod("${flyer}AFi1tSDK;", "AFAdRevenueData", "Z")
    if (tun.implementation!!.instructions.none { it.stringReferenceOrNull() == "tun0" })
        throw PatchException("Missing interface scan")
    tun.addInstructions(0, "const/4 v0, 0x0\nreturn v0")

    // Two classifiers iterate transport tables instead of using literal transport IDs.
    val type = "${metrica}coreapi/internal/system/NetworkType;"
    val classify = requireMethod("${metrica}impl/dh;", "a", type, "Landroid/net/ConnectivityManager;")
    if (classify.implementation!!.instructions.first().fieldReferenceOrNull()?.toString() != "$type->UNDEFINED:$type")
        throw PatchException("Missing AppMetrica network fallback")
    classify.addInstructions(0, "sget-object v0, $type->UNDEFINED:$type\nreturn-object v0")
    val table = requireMethod(if (dec) "Lkda;" else "Lk39;", "<init>", "V",
        "Landroid/net/ConnectivityManager;", if (dec) "Lote;" else "Lq3d;")
    val code = table.implementation!!.instructions
    if ((code[6] as? NarrowLiteralInstruction)?.narrowLiteral != 4 ||
        code[7].fieldReferenceOrNull()?.definingClass != (if (dec) "Lq8p;" else "Lojl;") ||
        code[8].methodReferenceOrNull()?.name != "<init>" || code[9].methodReferenceOrNull()?.name != "add" ||
        code[10].opcode == Opcode.MOVE_RESULT) throw PatchException("Unexpected diagnostics transport table")
    table.replaceInstruction(9, "nop")
}

val limitNetworkData = patch(
    name = "Limit VPN and network data collection",
    description = "Stops known VPN probes and limits SIM, carrier, Wi-Fi and DNS reads. Servers still see the connection IP. May affect sign-in, region selection and network diagnostics.",
    default = true,
) {
    targetMusic()
    execute {
        val dec = isDecember
        stopNetworkProbes(dec)
        limitTransports(dec)
        val location = "${metrica}locationinternal/impl/"
        val cellular = "${metrica}coreutils/internal/services/telephony/CellularNetworkTypeExtractor"
        val owners = listOf(
            "${passport}common/analytics/l;", "${passport}internal/common/e;", "${passport}internal/sloth/performers/e;",
            "${passport}internal/util/" + if (dec) "n;" else "o;",
            "${flyer}AFg1uSDK;", "${flyer}AFi1xSDK;", "${flyer}AFi1tSDK;", "${flyer}AFi1vSDK;",
            "Lcom/yandex/pulse/metrics/NetworkChangeDetector;", "$cellular\$a;", "$cellular\$b;",
        ) + listOf("mo", "no", "oo", "po", "ro", "ch").map { "${metrica}impl/$it;" } +
            listOf("n", "o", "p", "q", "r", "I", "A2", "C2", "z2").map { "$location$it;" } +
            if (dec) listOf("Lue90;", "Liv00;", "Lltp;", "Lru50;", "Lwp5;", "Ldha;", "Lv2x;", "Lhv1;",
                "Lkda;", "Ljm;", "Lbhn;", "Lht0;", "Lpm8;", "Lhvy;")
            else listOf("Lerd;", "Ln2u;", "Lzxh;", "Ll9y;", "Lr55;", "Lq6c;", "Lbkp;",
                "Lk39;", "Lhj;", "Lcfk;", "Lim0;", "Lz4k;", "Lm4u;")
        limitNetworkReads(owners, if (dec) "Ljm;" else "Lhj;")
    }
}
