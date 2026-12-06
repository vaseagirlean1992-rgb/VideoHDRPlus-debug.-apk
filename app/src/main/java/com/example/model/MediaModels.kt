package com.example.model

import android.net.Uri
import kotlinx.serialization.Serializable

enum class MediaKind {
    VIDEO,
    PHOTO,
    AUDIO
}

enum class UpscaleMode(val label: String) {
    AUTO("Automat (AI/GPU)"),
    MANUAL("Manual Pro")
}

enum class HdrProfile(val label: String, val isHdr: Boolean) {
    SDR_BT709("SDR BT.709", false),
    HDR10_PQ("HDR10 · BT.2020 PQ", true),
    HLG_BT2020("HLG · BT.2020", true),
    DOLBY_VISION("Dolby Vision", true),
    ULTRA_HDR_GAINMAP("Ultra HDR Gainmap", true)
}

enum class VideoResolutionPreset(
    val label: String,
    val targetWidth: Int?,
    val targetHeight: Int?
) {
    UHD_4K("4K UHD (3840×2160p)", 3840, 2160),
    QHD_2K("2K QHD (2560×1440p)", 2560, 1440),
    FHD_1080("Full HD (1920×1080p)", 1920, 1080),
    HD_720("HD (1280×720p)", 1280, 720),
    ORIGINAL("Rezoluție Nativă", null, null)
}

enum class VideoCodecPreset(val label: String, val shortTag: String, val mimeType: String) {
    HEVC_H265("H.265 / HEVC (4K HDR)", "HEVC", "video/hevc"),
    AVC_H264("H.264 / AVC (Compatibil)", "H.264", "video/avc"),
    AV1("AV1 (Eficiență Maximă)", "AV1", "video/av01")
}

enum class VideoAspectPreset(val label: String, val ratio: Float?) {
    ORIGINAL("Original", null),
    CINEMA_16_9("16:9 Cinema", 16f / 9f),
    VERTICAL_9_16("9:16 Reels", 9f / 16f),
    SQUARE_1_1("1:1 Pătrat", 1f),
    CLASSIC_4_3("4:3 Classic", 4f / 3f)
}

enum class HdrExportMode(val label: String, val description: String) {
    KEEP_HDR("Păstrează 10-bit HDR", "Menține gama dinamică BT.2020 HDR10/HLG nativă"),
    TONE_MAP_OPEN_GL("Tone-Map HDR → SDR (GPU)", "Conversie OpenGL echilibrată pentru orice ecran"),
    TONE_MAP_MEDIACODEC("Tone-Map Hardware", "Conversie MediaCodec (Android 12+)")
}

enum class ColorLutPreset(
    val label: String,
    val brightnessOffset: Float,
    val contrastOffset: Float,
    val saturationOffset: Float,
    val redScale: Float,
    val greenScale: Float,
    val blueScale: Float
) {
    NATURAL("Natural", 0f, 0f, 0f, 1f, 1f, 1f),
    HDR10_CINEMA("HDR10+ Cinema", 0.0f, 0.08f, 6f, 1.01f, 1.00f, 1.01f),
    VIVID_4K("Vivid 4K", 0.01f, 0.10f, 14f, 1.01f, 1.01f, 1.01f),
    TEAL_ORANGE("Teal & Orange", 0.0f, 0.10f, 8f, 1.06f, 1.00f, 0.94f),
    GOLDEN_HOUR("Golden Hour", 0.02f, 0.07f, 10f, 1.07f, 1.02f, 0.92f),
    NOIR_MONO("Noir HDR", 0.01f, 0.22f, -100f, 1f, 1f, 1f)
}

enum class AudioSpatialPreset(
    val label: String,
    val badge: String,
    val spatialWidth: Float,
    val bassBoostDb: Float,
    val clarityDb: Float,
    val masterGainDb: Float,
    val warmthDb: Float = 0f,
    val airDb: Float = 0f,
    val reverbMix: Float = 0f,
    val vocalFocus: Float = 0f
) {
    ORIGINAL("Original", "PCM", 0f, 0f, 0f, 0f),
    DOLBY_ATMOS_SURROUND("Atmos 3D Surround", "ATMOS", 0.85f, 4.0f, 3.5f, 1.5f, 1.5f, 2.5f, 0.16f, 0f),
    CINEMA_BASS("Cinema Sub-Bass", "BASS+", 0.65f, 7.5f, 2.0f, 1.0f, 2.5f, 1.5f, 0.12f, 0f),
    VOCAL_CLARITY("Dialog & Voce Clară", "VOICE", 0.25f, -1.5f, 5.5f, 2.0f, 1.0f, 3.0f, 0.04f, 0.65f),
    CONCERT_WIDE("Scenă Concert 360°", "360°", 1.0f, 3.5f, 4.0f, 1.0f, 1.5f, 3.5f, 0.28f, 0f),
    STUDIO_CLEAN_MASTER("Studio Clean Master", "STUDIO", 0.55f, 2.5f, 3.8f, 1.5f, 1.5f, 3.2f, 0.08f, 0.20f)
}

enum class AudioExportFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
    val shortBadge: String
) {
    MP3_ATMOS("MP3 · Dolby Atmos", "mp3", "audio/mpeg", "MP3 ATMOS"),
    M4A_AAC("M4A · AAC Dolby Atmos", "m4a", "audio/mp4", "M4A AAC"),
    WAV_LOSSLESS("WAV · Lossless Studio", "wav", "audio/wav", "WAV PCM"),
    OGG_OPUS("OGG · Opus Hi-Fi", "ogg", "audio/ogg", "OGG OPUS")
}

enum class AudioBitratePreset(val label: String, val bps: Int) {
    KBPS_320("320 kbps HD", 320_000),
    KBPS_384("384 kbps Pro", 384_000),
    KBPS_512("512 kbps Ultra", 512_000),
    LOSSLESS("1536+ kbps Lossless", 1_536_000)
}

enum class AudioSampleRatePreset(val label: String, val hz: Int) {
    SR_44100("44.1 kHz", 44_100),
    SR_48000("48 kHz Studio", 48_000),
    SR_96000("96 kHz Hi-Res", 96_000)
}

data class AudioEditState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val sourceFormatLabel: String = "",
    val sourceBitrateKbps: Int = 0,
    val sourceSampleRateHz: Int = 48_000,
    val sourceChannels: Int = 2,
    val sourceFileSizeBytes: Long = 0L,
    val durationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val upscaleMode: UpscaleMode = UpscaleMode.AUTO,
    val autoSummary: String = "",
    val audioPreset: AudioSpatialPreset = AudioSpatialPreset.DOLBY_ATMOS_SURROUND,
    val exportFormat: AudioExportFormat = AudioExportFormat.MP3_ATMOS,
    val bitratePreset: AudioBitratePreset = AudioBitratePreset.KBPS_320,
    val sampleRatePreset: AudioSampleRatePreset = AudioSampleRatePreset.SR_48000,
    val noiseReductionStrength: Float = 0.55f,
    val deHumEnabled: Boolean = true,
    val hiResRestoreStrength: Float = 0.65f,
    val spatialWidth: Float = 0.85f,
    val bassBoostDb: Float = 4.0f,
    val warmthDb: Float = 1.5f,
    val clarityDb: Float = 3.5f,
    val airDb: Float = 2.5f,
    val reverbMix: Float = 0.14f,
    val vocalFocusStrength: Float = 0f,
    val masterGainDb: Float = 1.5f,
    val balance: Float = 0f,
    val playbackSpeed: Float = 1.0f,
    val fadeInMs: Int = 0,
    val fadeOutMs: Int = 0,
    val loudnessNormalize: Boolean = true
)

enum class PhotoExportFormat(val label: String, val extension: String, val mimeType: String) {
    ULTRA_HDR_JPEG("Ultra HDR JPEG", "jpg", "image/jpeg"),
    JPEG("JPEG Pro (98%)", "jpg", "image/jpeg"),
    PNG("PNG Fără Pierderi", "png", "image/png"),
    WEBP("WebP HDR/Compact", "webp", "image/webp")
}

enum class PhotoResolutionPreset(val label: String, val maxEdgePx: Int?) {
    UHD_4K_3840("4K UHD (3840×2160p)", 3840),
    FHD_1920("Full HD (1920px)", 1920),
    ORIGINAL("Rezoluție Nativă", null)
}

enum class FileSizeTargetPreset(
    val label: String,
    val shortBadge: String,
    val maxBytes: Long?
) {
    UNLIMITED("Fără limită (Max Calitate)", "MAX", null),
    UNDER_2GB("≤ 2 GB (Din 4+ GB · Fără Pierdere)", "≤ 2 GB", 1_920_000_000L),
    UNDER_1GB("≤ 1 GB (Compact 4K/HD)", "≤ 1 GB", 960_000_000L),
    CUSTOM("Personalizat (MB / GB)", "CUSTOM", null)
}

data class VideoEditState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val sourceFileSizeBytes: Long = 0L,
    val upscaleMode: UpscaleMode = UpscaleMode.AUTO,
    val detailSharpness: Float = 0.55f,
    val denoiseDeblock: Float = 0.25f,
    val targetBitrateMbps: Int = 20,
    val fastTurboExport: Boolean = false,
    val fileSizeTargetPreset: FileSizeTargetPreset = FileSizeTargetPreset.UNLIMITED,
    val customMaxSizeMb: Int = 1920,
    val highEfficiencyVbr: Boolean = true,
    val autoUpscaleSummary: String = "",
    val audioOverlayUri: Uri? = null,
    val audioOverlayName: String? = null,
    val durationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val rotationDegrees: Float = 0f,
    val aspectPreset: VideoAspectPreset = VideoAspectPreset.ORIGINAL,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val hue: Float = 0f,
    val hdrPopGain: Float = 0.35f,
    val lutPreset: ColorLutPreset = ColorLutPreset.NATURAL,
    val audioPreset: AudioSpatialPreset = AudioSpatialPreset.DOLBY_ATMOS_SURROUND,
    val spatialWidth: Float = 0.85f,
    val bassBoostDb: Float = 4.0f,
    val clarityDb: Float = 3.5f,
    val masterGainDb: Float = 1.5f,
    val muteOriginalAudio: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val resolutionPreset: VideoResolutionPreset = VideoResolutionPreset.UHD_4K,
    val codecPreset: VideoCodecPreset = VideoCodecPreset.HEVC_H265,
    val hdrExportMode: HdrExportMode = HdrExportMode.KEEP_HDR
)

enum class ColorizeStyle(val label: String) {
    NATURAL_PORTRAIT("Portret Natural"),
    VINTAGE_WARM("Film Vintage Cald"),
    CINEMA_P3("Cinema 4K HDR")
}

data class HealSpot(
    val normX: Float,
    val normY: Float,
    val radiusNorm: Float = 0.032f
)

data class PhotoEditState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val isMonochromeSource: Boolean = false,
    val upscaleMode: UpscaleMode = UpscaleMode.AUTO,
    val autoUpscaleSummary: String = "",
    val skinCleanStrength: Float = 0f,
    val skinSmoothStrength: Float = 0f,
    val spotHealMode: Boolean = false,
    val spotHealBrushRadius: Float = 0.032f,
    val healSpots: List<HealSpot> = emptyList(),
    val oldPhotoRestoreStrength: Float = 0f,
    val colorizeStrength: Float = 0f,
    val colorizeStyle: ColorizeStyle = ColorizeStyle.NATURAL_PORTRAIT,
    val exposure: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val hdrGainBoost: Float = 0.05f,
    val vignette: Float = 0f,
    val sharpness: Float = 0.28f,
    val rotationDegrees: Int = 0,
    val flipHorizontal: Boolean = false,
    val aspectPreset: VideoAspectPreset = VideoAspectPreset.ORIGINAL,
    val lutPreset: ColorLutPreset = ColorLutPreset.NATURAL,
    val exportFormat: PhotoExportFormat = PhotoExportFormat.ULTRA_HDR_JPEG,
    val resolutionPreset: PhotoResolutionPreset = PhotoResolutionPreset.UHD_4K_3840
)

data class InspectedMediaInfo(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val containerFormat: String,
    val fileSizeBytes: Long,
    val mediaKind: MediaKind,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val frameRate: Float,
    val videoCodec: String,
    val hdrProfile: HdrProfile,
    val colorStandardLabel: String,
    val bitDepthLabel: String,
    val audioCodec: String,
    val audioChannels: Int,
    val audioSampleRateHz: Int,
    val audioBitrateBps: Int = 0,
    val isDolbyAtmosOrMultiChannel: Boolean,
    val hasUltraHdrGainmap: Boolean
)

data class DeviceCapabilities(
    val supports4kHevcEncode: Boolean = false,
    val supportsHdr10Encode: Boolean = false,
    val supportsAv1Encode: Boolean = false,
    val supportsUltraHdrGainmap: Boolean = false,
    val spatialAudioAvailable: Boolean = false,
    val spatialAudioEnabled: Boolean = false,
    val hdrDisplaySupported: Boolean = false,
    val maxHardwareVideoWidth: Int = 3840,
    val maxHardwareVideoHeight: Int = 2160
)

sealed interface ExportUiState {
    data object Idle : ExportUiState
    data class Processing(
        val progressPercent: Int,
        val stageLabel: String,
        val etaLabel: String = ""
    ) : ExportUiState
    data class Success(
        val outputUri: Uri,
        val fileName: String,
        val summary: String,
        val isVideo: Boolean,
        val isAudio: Boolean = false,
        val detailNote: String = ""
    ) : ExportUiState
    data class Error(val message: String) : ExportUiState
}

@Serializable
data class RecentProjectRecord(
    val id: String,
    val title: String,
    val uriString: String,
    val kind: String,
    val badge: String,
    val resolutionLabel: String,
    val timestampMs: Long
)
