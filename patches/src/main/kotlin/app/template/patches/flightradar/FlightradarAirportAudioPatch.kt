package app.template.patches.flightradar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.template.patches.shared.Constants.FLIGHTRADAR_COMPATIBILITY
import app.template.patches.shared.clearBody
import org.w3c.dom.Element

val AirportAudioEnabledFingerprint = Fingerprint(
    definingClass = "Lapp/template/extension/extension/Fr24AirportAudio;",
    name = "isEnabled",
)

private const val PLAYBACK_PERMISSION = "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"

// Audio only keeps playing in the background from a declared foreground service.
private val audioServicePatch = resourcePatch {
    compatibleWith(FLIGHTRADAR_COMPATIBILITY)

    execute {
        document("AndroidManifest.xml").use { document ->
            val manifest = document.documentElement
            val application = document.getElementsByTagName("application").item(0) as Element

            val permission = document.createElement("uses-permission")
            permission.setAttribute("android:name", PLAYBACK_PERMISSION)
            manifest.insertBefore(permission, application)

            val service = document.createElement("service")
            service.setAttribute("android:name", "app.template.extension.extension.Fr24AudioService")
            service.setAttribute("android:exported", "false")
            service.setAttribute("android:foregroundServiceType", "mediaPlayback")
            application.appendChild(service)
        }
    }
}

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
    dependsOn(flightradarAirportStreamsPatch, audioServicePatch)

    execute {
        AirportAudioEnabledFingerprint.method.apply {
            clearBody()
            addInstructions(0, "const/4 v0, 0x1\nreturn v0")
        }
    }
}
