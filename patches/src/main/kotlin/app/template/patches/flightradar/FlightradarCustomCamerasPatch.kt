package app.template.patches.flightradar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.template.patches.shared.Constants.FLIGHTRADAR_COMPATIBILITY
import app.template.patches.shared.clearBody

val CustomCamerasEnabledFingerprint = Fingerprint(
    definingClass = "Lapp/template/extension/extension/Fr24Cameras;",
    name = "isEnabled",
)

@Suppress("unused")
val flightradarCustomCamerasPatch = bytecodePatch(
    name = "Custom airport cameras",
    description = "Lets you add YouTube videos and live streams to any airport, next to " +
        "Flightradar24's own live streams.",
    default = false,
) {
    compatibleWith(FLIGHTRADAR_COMPATIBILITY)

    dependsOn(flightradarAirportStreamsPatch)

    execute {
        CustomCamerasEnabledFingerprint.method.apply {
            clearBody()
            addInstructions(0, "const/4 v0, 0x1\nreturn v0")
        }
    }
}
