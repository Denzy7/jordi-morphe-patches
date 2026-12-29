package app.template.patches.flightradar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.stringOption
import app.morphe.patcher.util.smali.ExternalLabel
import app.template.patches.shared.Constants.FLIGHTRADAR_COMPATIBILITY
import app.template.patches.shared.clearBody
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val STREAMS = "Lapp/template/extension/extension/Fr24AirportStreams;"
private const val PINS = "Lapp/template/extension/extension/Fr24StreamPins;"
private const val BRIDGE = "Lapp/template/extension/extension/Fr24StreamBridge;"

// ImageCarousel(modifier, images, Boolean, state, onClick, content, composer, changed): the
// photo carousel of the airport and aircraft panels. R8 keeps the source file name.
val ImageCarouselFingerprint = Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/util/List;", "Z", "L", "L", "L", "L", "I"),
    custom = { _, classDef -> classDef.sourceFile == "ImageCarousel.kt" },
)

// AndroidView(factory, modifier, update, composer, changed, default). The five and seven
// parameter siblings in the same file do not match.
val ComposeAndroidViewFingerprint = Fingerprint(
    returnType = "V",
    parameters = listOf("L", "L", "L", "L", "I", "I"),
    custom = { _, classDef -> classDef.sourceFile == "AndroidView.android.kt" },
)

// The airport panel view model's suspend function that receives the database airport (with
// its IATA code) together with the server response (with its photos).
val AirportPanelResponseFingerprint = Fingerprint(
    returnType = "Ljava/lang/Object;",
    parameters = listOf(
        "L", "Lcom/flightradar24free/entity/AirportResponse;", "Z", "Ljava/lang/Integer;", "L",
    ),
)

// AirportData(id, latitude, longitude, altitude, iata, icao, lid, name, city, country, size,
// countryId, timezone).
val AirportDataConstructorFingerprint = Fingerprint(
    name = "<init>",
    parameters = listOf(
        "I", "D", "D", "I", "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;",
        "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;", "I", "I", "L",
    ),
    custom = { _, classDef -> classDef.sourceFile == "AirportData.kt" },
)

// addAirportMarker(map, icons, position, airportId, title, selected, size): every airport pin
// on the live map goes through this helper.
val AirportMarkerFingerprint = Fingerprint(
    returnType = "Lcom/google/android/gms/maps/model/Marker;",
    parameters = listOf(
        "Lcom/google/android/gms/maps/GoogleMap;", "L", "Lcom/google/android/gms/maps/model/LatLng;",
        "I", "Ljava/lang/String;", "Z", "I",
    ),
    custom = { _, classDef -> classDef.sourceFile == "MapHelper.kt" },
)

val StreamListUrlFingerprint = Fingerprint(
    definingClass = STREAMS,
    name = "getListUrl",
)

val StreamBridgeFingerprint = Fingerprint(
    definingClass = BRIDGE,
    name = "invoke",
)

@Suppress("unused")
val flightradarAirportStreamsPatch = bytecodePatch(
    name = "Airport live streams",
    description = "Adds Live and Photos tabs to the picture area of airports that have a " +
        "Flightradar24 YouTube live stream, as on the website. The stream plays in YouTube's " +
        "embedded player, in the panel or in a floating window, or opens in the YouTube app.",
    default = true,
) {
    compatibleWith(FLIGHTRADAR_COMPATIBILITY)

    extendWith("extensions/extension.mpe")

    val streamListUrl by stringOption(
        key = "streamListUrl",
        default = null,
        title = "Stream list URL",
        description = "JSON object that maps IATA airport codes to YouTube video ids. A built-in " +
            "list is used until it loads.",
        required = false,
    )

    execute {
        FR24ApplicationOnCreateFingerprint.method.addInstructions(
            0,
            "invoke-static {p0}, $STREAMS->init(Ljava/lang/Object;)V",
        )

        AirportPanelResponseFingerprint.method.addInstructions(
            0,
            "invoke-static/range {p1 .. p2}, $STREAMS->remember(Ljava/lang/Object;Ljava/lang/Object;)V",
        )

        // Doubles take two registers, so the id is p1 and the six strings start at p7.
        AirportDataConstructorFingerprint.method.apply {
            val end = implementation!!.instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
            addInstructions(
                end,
                """
                invoke-static {p1, p7}, $STREAMS->rememberId(ILjava/lang/String;)V
                invoke-static/range {p7 .. p12}, $STREAMS->rememberDetails(${"Ljava/lang/String;".repeat(6)})V
                """.trimIndent(),
            )
        }

        AirportMarkerFingerprint.method.apply {
            val add = implementation!!.instructions.indexOfFirst { instruction ->
                val called = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                called?.definingClass == "Lcom/google/android/gms/maps/GoogleMap;" &&
                    called.parameterTypes.singleOrNull()?.toString() ==
                    "Lcom/google/android/gms/maps/model/MarkerOptions;"
            }
            val options = getInstruction<FiveRegisterInstruction>(add).registerD
            addInstructions(add, "invoke-static {v$options}, $PINS->badge(Ljava/lang/Object;)V")
            // The helper reuses the register of "selected", so read it on entry.
            addInstructions(0, "invoke-static {p3, p5, p6}, $PINS->begin(IZI)V")
        }

        val androidView = ComposeAndroidViewFingerprint.method
        val types = androidView.parameterTypes.map { it.toString() }
        StreamBridgeFingerprint.classDef.interfaces.add(types[0])

        // Both composables open their own group, so choosing between them needs no extra one.
        // The locals are free here: the original body has not started.
        ImageCarouselFingerprint.method.apply {
            addInstructionsWithLabels(
                0,
                """
                invoke-static/range {p1 .. p1}, $STREAMS->hasStream(Ljava/util/List;)Z
                move-result v0
                if-eqz v0, :original_carousel
                move-object/from16 v6, p1
                const/4 v7, 0x1
                new-instance v0, $BRIDGE
                invoke-direct {v0, v6, v7}, $BRIDGE-><init>(Ljava/util/List;Z)V
                move-object/from16 v1, p0
                const/4 v7, 0x0
                new-instance v2, $BRIDGE
                invoke-direct {v2, v6, v7}, $BRIDGE-><init>(Ljava/util/List;Z)V
                move-object/from16 v3, p6
                const/4 v4, 0x0
                const/4 v5, 0x0
                invoke-static/range {v0 .. v5}, ${androidView.definingClass}->${androidView.name}(${types.joinToString("")})V
                return-void
                """.trimIndent(),
                ExternalLabel("original_carousel", getInstruction(0)),
            )
        }

        streamListUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { url ->
            StreamListUrlFingerprint.method.apply {
                clearBody()
                addInstructions(0, "const-string v0, \"$url\"\nreturn-object v0")
            }
        }
    }
}
