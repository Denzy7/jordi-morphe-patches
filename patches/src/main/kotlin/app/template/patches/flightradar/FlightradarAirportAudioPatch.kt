package app.template.patches.flightradar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.template.patches.shared.Constants.FLIGHTRADAR_COMPATIBILITY
import app.template.patches.shared.clearBody

val AirportAudioEnabledFingerprint = Fingerprint(
    definingClass = "Lapp/template/extension/extension/Fr24AirportAudio;",
    name = "isEnabled",
)

@Suppress("unused")
val flightradarAirportAudioPatch = bytecodePatch(
    name = "Airport audio",
    description = "Adds an ATC button to the picture area of airports. It plays an audio stream " +
        "from an address you enter for that airport, such as your own receiver. No addresses " +
        "are included.",
    default = false,
) {
    compatibleWith(FLIGHTRADAR_COMPATIBILITY)

    // Provides the tab bar that the button is part of.
    dependsOn(flightradarAirportStreamsPatch)

    execute {
        AirportAudioEnabledFingerprint.method.apply {
            clearBody()
            addInstructions(0, "const/4 v0, 0x1\nreturn v0")
        }
    }
}
