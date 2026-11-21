package com.groovebox.persistence

import com.groovebox.EngineType
import com.groovebox.GrooveboxState
import com.groovebox.TrackState
import java.io.*

actual object PersistenceManager {
    private fun sanitizeFileName(name: String, requiredExt: String? = null): String {
        val base = File(name).name.replace("..", "_").trim()
        val safe = if (base.isEmpty() || base == ".") "untitled" else base
        return if (requiredExt != null && !safe.endsWith(requiredExt)) "$safe$requiredExt" else safe
    }

    private inline fun atomicWrite(dest: File, write: (OutputStream) -> Unit) {
        val parent = dest.parentFile ?: throw IOException("No parent directory for ${dest.path}")
        if (!parent.exists()) parent.mkdirs()
        val tmp = File(parent, "${dest.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            write(fos)
            fos.flush()
            try { fos.fd.sync() } catch (_: SyncFailedException) {}
        }
        if (!tmp.renameTo(dest)) {
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.delete()
                throw IOException("Failed to rename ${tmp.path} to ${dest.path}")
            }
        }
    }

    actual fun getLoomFolder(): File {
        val userHome = System.getProperty("user.home")
        val loomDir = File(userHome, "Documents/Loom")
        if (!loomDir.exists()) loomDir.mkdirs()
        return loomDir
    }

    private fun getProjectsDir(): File {
        val dir = File(getLoomFolder(), "Projects")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    actual fun saveProject(state: GrooveboxState, fileName: String) {
        try {
            val file = File(getProjectsDir(), sanitizeFileName(fileName, ".gbx"))
            atomicWrite(file) { out -> ObjectOutputStream(out).use { it.writeObject(state) } }
        } catch (e: Exception) { e.printStackTrace() }
    }

    actual fun loadProject(fileName: String): GrooveboxState? {
        try {
            val file = File(getProjectsDir(), sanitizeFileName(fileName, ".gbx"))
            if (!file.exists()) return null
            ObjectInputStream(FileInputStream(file)).use {
                return it.readObject() as? GrooveboxState
            }
        } catch (e: Exception) { e.printStackTrace() }
        return null
    }

    actual fun listProjects(): List<String> = getProjectsDir().listFiles { _, name -> name.endsWith(".gbx") }?.map { it.name } ?: emptyList()

    actual fun deleteProject(fileName: String): Boolean =
        File(getProjectsDir(), sanitizeFileName(fileName)).let { if (it.exists()) it.delete() else false }

    actual fun copyProject(fileName: String): Boolean {
        try {
            val safeName = sanitizeFileName(fileName)
            val source = File(getProjectsDir(), safeName)
            if (!source.exists()) return false
            val destName = safeName.removeSuffix(".gbx") + "_copy.gbx"
            val dest = File(getProjectsDir(), destName)
            source.copyTo(dest, overwrite = true)
            return true
        } catch (e: Exception) { return false }
    }

    actual fun clearAssignments() {}

    actual fun saveTrackPreset(trackState: TrackState, name: String) {
        try {
            val engineDir = File(File(getLoomFolder(), "Presets"), trackState.engineType.name)
            if (!engineDir.exists()) engineDir.mkdirs()
            val file = File(engineDir, sanitizeFileName(name, ".gbp"))
            atomicWrite(file) { out -> ObjectOutputStream(out).use { it.writeObject(trackState) } }
        } catch (e: Exception) { e.printStackTrace() }
    }

    actual fun loadTrackPreset(engineType: EngineType, name: String): TrackState? {
        try {
            val engineDir = File(File(getLoomFolder(), "Presets"), engineType.name)
            val file = File(engineDir, sanitizeFileName(name, ".gbp"))
            if (!file.exists()) return null
            ObjectInputStream(FileInputStream(file)).use { return it.readObject() as? TrackState }
        } catch (e: Exception) { }
        return null
    }

    actual fun listTrackPresets(engineType: EngineType): List<String> {
        val engineDir = File(File(getLoomFolder(), "Presets"), engineType.name)
        return engineDir.listFiles { _, name -> name.endsWith(".gbp") }?.map { it.name.removeSuffix(".gbp") } ?: emptyList()
    }

    actual fun saveSequence(trackState: TrackState, name: String) {
        try {
            val seqDir = File(getLoomFolder(), "Sequences")
            if (!seqDir.exists()) seqDir.mkdirs()
            val file = File(seqDir, sanitizeFileName(name, ".gbs"))
            atomicWrite(file) { out -> ObjectOutputStream(out).use { it.writeObject(trackState) } }
        } catch (e: Exception) { e.printStackTrace() }
    }

    actual fun listSequences(): List<String> {
        val seqDir = File(getLoomFolder(), "Sequences")
        return seqDir.listFiles { _, name -> 
            name.endsWith(".gbs") || name.endsWith(".mid") || name.endsWith(".midi") 
        }?.map { it.name.removeSuffix(".gbs") } ?: emptyList()
    }


    actual fun loadSequence(targetTrack: TrackState, name: String): TrackState? {
        try {
            val seqDir = File(getLoomFolder(), "Sequences")
            val file = File(seqDir, sanitizeFileName(name, ".gbs"))
            if (!file.exists()) return null
            ObjectInputStream(FileInputStream(file)).use {
                val sourceTrack = it.readObject() as? TrackState ?: return null
                return targetTrack.copy(steps = sourceTrack.steps, drumSteps = sourceTrack.drumSteps)
            }
        } catch (e: Exception) { e.printStackTrace() }
        return null
    }

    actual fun loadMidiSequence(targetTrack: TrackState, path: String): TrackState? {
        try {
            val file = File(path)
            if (!file.exists()) return null
            return FileInputStream(file).use { input ->
                com.groovebox.midi.MidiParser.parseMidiToTrackState(input, targetTrack)
            }
        } catch (e: Exception) { e.printStackTrace() }
        return null
    }


    actual fun copyWavetablesToFilesDir() { /* TODO: Copy from JAR resources */ }
    actual fun copySoundFontsToFilesDir() { /* TODO: Copy from JAR resources */ }
    actual fun copyDefaultsToFilesDir() { /* TODO: Copy from JAR resources */ }
    actual fun migrateToExternalStorage() {}

    private fun getMidiSettingsFile(): File = File(getLoomFolder(), "midi-settings.gbs")

    actual fun saveMidiSettings(settings: com.groovebox.midi.MidiSettings) {
        try {
            atomicWrite(getMidiSettingsFile()) { out -> ObjectOutputStream(out).use { it.writeObject(settings) } }
        } catch (e: Exception) { e.printStackTrace() }
    }

    actual fun loadMidiSettings(): com.groovebox.midi.MidiSettings? {
        try {
            val file = getMidiSettingsFile()
            if (!file.exists()) return null
            ObjectInputStream(FileInputStream(file)).use {
                return it.readObject() as? com.groovebox.midi.MidiSettings
            }
        } catch (e: Exception) { e.printStackTrace() }
        return null
    }
}
