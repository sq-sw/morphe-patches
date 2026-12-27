package app.shared

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.Opcode

private const val passport = "Lcom/yandex/passport/"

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

internal fun stopPassportProbe(request: MutableMethod, caller: MutableMethod, watcher: MutableMethod, report: MutableMethod) {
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

    if (watcher.implementation!!.instructions.none {
            it.stringReferenceOrNull() == "Failed to register vpn network callback"
        }) throw PatchException("Missing Passport VPN watcher")
    watcher.addInstructions(0, "sget-object v0, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;\nreturn-object v0")

    val code = report.implementation!!.instructions
    val key = code.indexOfFirst { it.stringReferenceOrNull() == "vpn_status" }
    val send = code.getOrNull(key + 4)?.methodReferenceOrNull()
    if (key < 0 || code[key + 3].opcode != Opcode.APUT_OBJECT || send?.returnType != "V" ||
        send.parameterTypes.lastOrNull()?.toString()?.startsWith("[${passport}internal/report/") != true)
        throw PatchException("Unexpected Passport VPN status report")
    report.replaceInstruction(key + 4, "nop")
}

internal fun limitVpnTransport(owners: List<String>) {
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
}

internal fun limitNetworkReads(owners: List<String>, diagnosticOwner: String? = null) {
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
                    owner == diagnosticOwner) {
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
                    // Only legacy reporters. Leave functional connectivity checks alone.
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
