package app.apps

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.shared.*
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction

private const val passport = "Lcom/yandex/passport/"
private const val metrica = "Lio/appmetrica/analytics/"

internal fun limitYandexNetwork(weather: Boolean) {
    val network = passport + "data/network/"
    val owner = network + if (weather) "v;" else "f1;"
    val params = network + if (weather) "v\$c;" else "e1;"
    val continuation = if (weather) "Ld95;" else "Lkotlin/coroutines/jvm/internal/ContinuationImpl;"
    val request = requireMethod(owner, if (weather) "r" else "c", "Ljava/lang/Object;", params, continuation)
    val caller = requireMethod(owner, if (weather) "v" else "g", "Ljava/io/Serializable;", params, continuation)
    val watcher = requireMethod(passport + "internal/common/" + if (weather) "l;" else "f;",
        if (weather) "c" else "b", "Ljava/lang/Object;",
        if (weather) "Lyn3;" else passport + "internal/usecase/vpn/a;", continuation)
    val report = requireMethod(passport + "internal/usecase/vpn/" + if (weather) "d;" else "b;",
        if (weather) "d" else "c", "Ljava/lang/Object;", "Ljava/lang/String;", if (weather) "La95;" else "Lm56;")
    stopPassportProbe(request, caller, watcher, report)

    limitVpnTransport(if (weather) listOf(passport + "internal/sloth/e;", "Lp3g;", "Lk5;")
        else listOf(passport + "internal/sloth/c;", "Llhg;", "Lio/sentry/android/core/a1;"))
    val type = metrica + "coreapi/internal/system/NetworkType;"
    requireMethod(metrica + "impl/pg;", "a", type, "Landroid/net/ConnectivityManager;")
        .addInstructions(0, "sget-object v0, $type->UNDEFINED:$type\nreturn-object v0")

    // Remove only the VPN entry in the diagnostic transport set.
    val monitor = if (weather) "Lev6;" else "Lcom/yandex/quark/network/internal/monitor/defaultnetwork/b;"
    val table = requireMethod(monitor, "<init>", "V", "Landroid/net/ConnectivityManager;", if (weather) "Lj3i;" else "Lgna;")
    val code = table.implementation!!.instructions
    val add = if (weather) 12 else 10
    if ((code[add - 3] as? NarrowLiteralInstruction)?.narrowLiteral != 4 ||
        code[add - 1].methodReferenceOrNull()?.name != "<init>" ||
        code[add].methodReferenceOrNull()?.name != "add" || code[add + 1].opcode == Opcode.MOVE_RESULT)
        throw PatchException("Unexpected transport set")
    table.replaceInstruction(add, "nop")

    if (weather) {
        val metrics = requireMethod("Lhwe;", "d", "Ljava/lang/Object;", "Lhwe;", "Landroid/content/Intent;",
            "Ljava/lang/String;", "Z", "Z", continuation)
        val body = metrics.implementation!!.instructions
        val key = body.indexOfFirst { it.stringReferenceOrNull() == "vpnEnabled" }
        if (key < 33 || body[key - 33].opcode != Opcode.IF_NEZ ||
            body[key - 30].methodReferenceOrNull()?.name != "getAllNetworks" ||
            body[key + 1].methodReferenceOrNull()?.name != "put" || body[key + 2].opcode != Opcode.CONST_STRING)
            throw PatchException("Unexpected Weather VPN field")
        // Follow the missing-service path to skip enumeration and omit the field entirely.
        metrics.replaceInstruction(key + 1, "nop")
        metrics.replaceInstruction(key - 33, "nop")
    }

    val cellular = metrica + "coreutils/internal/services/telephony/CellularNetworkTypeExtractor"
    val owners = listOf(monitor, "Lcom/yandex/pulse/metrics/NetworkChangeDetector;", "$cellular\$a;", "$cellular\$b;") +
        listOf("Qn", "Rn", "Sn", "Tn", "Vn", "og").map { metrica + "impl/$it;" } +
        listOf("c2", "o", "p", "P", "q", "r", "r1", "s").map { metrica + "locationinternal/impl/$it;" } +
        if (weather) listOf(passport + "common/analytics/i;", passport + "internal/common/e;",
            passport + "internal/sloth/performers/f;", "Lc2x;", "Lcv6;", "Ld1r;", "Ldv6;", "Lo0r;", "Lp0r\$a\$a;",
            "Lp3g;", "Lru/yandex/weatherplugin/newui/a\$a;", "Lt0v;", "Lyal;", "Lz13;", "Lzhg;")
        else listOf(passport + "common/analytics/f;", passport + "internal/common/d;",
            passport + "internal/sloth/performers/d;", "Lcom/yx360/env/provider/internal/info/a;", "Ldm7;",
            "Lio/sentry/android/core/o0;", "Ll4s;", "Llhg;", "Lq4k;", "Lqc4;", "Ltys;", "Lvcu;")
    limitNetworkReads(owners)
}
