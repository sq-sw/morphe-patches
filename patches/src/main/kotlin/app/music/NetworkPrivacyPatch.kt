package app.music

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.shared.fieldReferenceOrNull
import app.shared.methodReferenceOrNull
import app.shared.stringReferenceOrNull
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val passport = "Lcom/yandex/passport/"
private const val metrica = "Lio/appmetrica/analytics/"
private const val flyer = "Lcom/appsflyer/internal/"
private const val capabilities = "Landroid/net/NetworkCapabilities;"

// Remove the call itself. Overwriting only move-result would still collect the data.
private fun MutableMethod.redact(index: Int, type: String, value: String) {
    val code = implementation!!.instructions
    val result = code[index + 1]
    val expected = if (type.startsWith("L")) Opcode.MOVE_RESULT_OBJECT else Opcode.MOVE_RESULT
    if (code[index].opcode != Opcode.INVOKE_VIRTUAL || result.opcode != expected) {
        throw PatchException("Unexpected network read in $this at $index")
    }
    val reg = (result as OneRegisterInstruction).registerA
    if (value == "emptyList") {
        replaceInstruction(index, "invoke-static {}, Ljava/util/Collections;->emptyList()Ljava/util/List;")
    } else {
        replaceInstruction(index + 1, if (value == "emptyString") "const-string v$reg, \"\""
            else "const/16 v$reg, $value")
        replaceInstruction(index, "nop")
    }
}

private fun BytecodePatchContext.stopNetworkProbes(dec: Boolean) {
    val continuation = if (dec) "Lsr8;" else "Lin7;"
    val network = "${passport}data/network/"
    val owner = network + if (dec) "d1;" else "y0;"
    val params = network + if (dec) "z0;" else "u0;"
    val request = requireMethod(owner, if (dec) "r" else "m", "Ljava/lang/Object;", params, continuation)
    val caller = requireMethod(owner, if (dec) "v" else "q", "Ljava/io/Serializable;", params, continuation)
    val body = caller.implementation!!
    val call = body.instructions.singleOrNull { it.methodReferenceOrNull()?.toString() == request.toString() }
    if (request.implementation!!.instructions.none { it.stringReferenceOrNull() == "/tmgrdfrend/checkvpn" } ||
        call == null || body.tryBlocks.none { block ->
            call.location.codeAddress in block.startCodeAddress until block.startCodeAddress + block.codeUnitCount &&
                block.exceptionHandlers.any { it.exceptionType == null || it.exceptionType == "Ljava/lang/Throwable;" }
        }) throw PatchException("Unexpected Passport VPN request or error handler")
    // Let Passport handle a local network failure. Never fabricate a server response.
    request.addInstructions(0, """
        new-instance v0, Ljava/io/IOException;
        invoke-direct {v0}, Ljava/io/IOException;-><init>()V
        throw v0
    """.trimIndent())

    val watcher = requireMethod("${passport}internal/common/" + if (dec) "j;" else "k;",
        "b", "Ljava/lang/Object;", if (dec) "${passport}internal/usecase/r;" else "Lu810;", continuation)
    if (watcher.implementation!!.instructions.none {
            it.stringReferenceOrNull() == "Failed to register vpn network callback"
        }) throw PatchException("Missing Passport VPN watcher")
    watcher.addInstructions(0, "sget-object v0, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;\nreturn-object v0")

    val report = requireMethod("${passport}internal/usecase/vpn/f;", if (dec) "b" else "d",
        "Ljava/lang/Object;", "Ljava/lang/String;", "Lkotlin/coroutines/Continuation;")
    val code = report.implementation!!.instructions
    val key = code.indexOfFirst { it.stringReferenceOrNull() == "vpn_status" }
    val send = code.getOrNull(key + 4)?.methodReferenceOrNull()
    if (key < 0 || code[key + 3].opcode != Opcode.APUT_OBJECT || send?.returnType != "V" ||
        send.parameterTypes.lastOrNull()?.toString()?.startsWith("[${passport}internal/report/") != true)
        throw PatchException("Unexpected Passport VPN status report")
    report.replaceInstruction(key + 4, "nop")

    if (dec) {
        // Both lightweight and background starts enter this component, including on upgrades.
        val start = requireMethod("Lcqn;", "a", "V", "Z")
        if (start.implementation!!.instructions.none { it.stringReferenceOrNull() == "Failed to start MOB" })
            throw PatchException("Missing MOB initialization")
        start.addInstructions(0, "return-void")
    }
}

private fun BytecodePatchContext.limitTransports(dec: Boolean) {
    val owners = listOf("${passport}internal/sloth/e;", "${flyer}AFi1uSDK;", "${flyer}AFi1vSDK;",
        "Lru/kinopoisk/sdk/easylogin/internal/P6;") +
        if (dec) listOf("Lpf90;", "Lpx0;", "Lqpu;")
        else listOf("Lmf10;", "Lcom/yandex/plus/pay/ui/common/api/log/f;")
    for (owner in owners) {
        var removed = 0
        for (method in mutableClassDefBy(owner).methods) {
            val code = method.implementation?.instructions ?: continue
            for (i in code.lastIndex downTo 1) {
                val target = code[i].methodReferenceOrNull() ?: continue
                if (target.definingClass != capabilities) continue
                val constant = code[i - 1] as? NarrowLiteralInstruction ?: continue
                val arg = (code[i] as? FiveRegisterInstruction)?.registerD ?: continue
                if (arg != (constant as? OneRegisterInstruction)?.registerA) continue
                if (target.name == "hasTransport" && constant.narrowLiteral == 4) {
                    method.redact(i, target.returnType, "0")
                    removed++
                } else if (target.name == "hasCapability" && constant.narrowLiteral == 15) {
                    method.redact(i, target.returnType, "0")
                }
            }
        }
        if (removed != 1) throw PatchException("Expected one VPN transport read in $owner, found $removed")
    }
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

val limitNetworkData = bytecodePatch(
    name = "Limit VPN and network data collection",
    description = "Stops known VPN probes and limits SIM, carrier, Wi-Fi and DNS reads. Servers still see the connection IP. May affect sign-in, region selection and network diagnostics.",
    default = true,
) {
    compatibleWith(MUSIC_COMPATIBILITY)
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
        for (owner in owners) {
            var edits = 0
            for (method in mutableClassDefBy(owner).methods) {
                val code = method.implementation?.instructions ?: continue
                // Shrinking a call can remove a switch payload's alignment nop.
                for (i in code.indices.reversed()) {
                    val field = code[i].fieldReferenceOrNull()
                    if (code[i].opcode == Opcode.IGET && field?.definingClass == "Landroid/content/res/Configuration;" &&
                        (field.name == "mcc" || field.name == "mnc")) {
                        method.replaceInstruction(i, "const/16 v${(code[i] as OneRegisterInstruction).registerA}, 0")
                        edits++
                        continue
                    }
                    val call = code[i].methodReferenceOrNull() ?: continue
                    // The station diagnostics report only needs an optional IP version.
                    // Leave interface enumeration for multicast device discovery alone.
                    if (call.toString() == "Ljava/net/NetworkInterface;->getNetworkInterfaces()Ljava/util/Enumeration;" &&
                        owner == (if (dec) "Ljm;" else "Lhj;")) {
                        method.replaceInstruction(i, "invoke-static {}, Ljava/util/Collections;->emptyEnumeration()Ljava/util/Enumeration;")
                        edits++
                        continue
                    }
                    val value = when (call.definingClass) {
                        "Landroid/telephony/TelephonyManager;" -> when (call.name) {
                            "getSimOperator", "getSimOperatorName", "getSimCountryIso", "getNetworkOperator",
                            "getNetworkOperatorName", "getNetworkCountryIso" -> "emptyString"
                            "getCellLocation", "isNetworkRoaming", "getPhoneType", "getDataNetworkType", "getNetworkType" -> "0"
                            "getAllCellInfo" -> "emptyList"
                            else -> continue
                        }
                        "Landroid/telephony/SubscriptionManager;" -> if (call.name == "getActiveSubscriptionInfoList") "emptyList" else continue
                        "Landroid/net/LinkProperties;" -> when (call.name) {
                            "getPrivateDnsServerName", "isPrivateDnsActive", "getDomains" -> "0"
                            "getDnsServers" -> "emptyList"
                            else -> continue
                        }
                        "Landroid/net/wifi/WifiManager;" -> if (call.name == "getScanResults") "emptyList" else continue
                        "Landroid/net/wifi/WifiInfo;" -> when (call.name) {
                            "getSSID" -> "emptyString"
                            "getBSSID", "getIpAddress" -> "0"
                            else -> continue
                        }
                        // Only legacy reporters. Keep Music's Wi-Fi-only downloads and roaming preferences.
                        "Landroid/net/NetworkInfo;" -> when (call.name) {
                            "getType" -> "-1"
                            "getSubtype" -> "0"
                            else -> continue
                        }
                        else -> continue
                    }
                    method.redact(i, call.returnType, value)
                    edits++
                }
            }
            if (edits == 0) throw PatchException("Missing network data read in $owner")
        }
    }
}
