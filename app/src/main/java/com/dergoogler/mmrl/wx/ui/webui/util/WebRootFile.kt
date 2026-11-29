package com.dergoogler.mmrl.wx.ui.webui.util

import dev.mmrlx.nio.SuFile
import dev.mmrlx.nio.inputStream
import dev.mmrlx.utilities.io.emptyInputStream
import dev.mmrlx.webui.bundle.BundleFile
import java.io.File
import java.io.InputStream

interface WebRootFile {
    val path: String
    val canonicalPath: String
    fun getCanonicalDirPath(): String
    fun getCanonicalFileIfChild(
        child: String,
    ): WebRootFile?

    fun lastModified(): Long = -1L
    val name: String
    fun exists(): Boolean
    fun isFile(): Boolean
    fun isDirectory(): Boolean
    fun length(): Long
    fun readBytes(): ByteArray
    fun inputStream(): InputStream
    fun list(): Array<String>
    fun listFiles(): Array<WebRootFile>

    companion object {

        fun File.toWebRootFile(): WebRootFile {
            val file: File = this

            return object : WebRootFile {
                override val path: String = file.path
                override val canonicalPath: String
                    get() = file.canonicalPath

                override fun getCanonicalDirPath(): String =
                    file.canonicalFile.parent ?: file.canonicalPath

                override fun getCanonicalFileIfChild(
                    child: String,
                ): WebRootFile? {
                    val parentCanonicalPath = getCanonicalDirPath()
                    val childCanonicalPath =
                        File(this@toWebRootFile, child).canonicalPath

                    return if (childCanonicalPath.startsWith(parentCanonicalPath)) {
                        File(childCanonicalPath).toWebRootFile()
                    } else {
                        null
                    }
                }

                override fun lastModified(): Long = file.lastModified()

                override val name: String
                    get() = file.name

                override fun exists(): Boolean = file.exists()

                override fun isFile(): Boolean = file.isFile

                override fun isDirectory(): Boolean = file.isDirectory

                override fun length(): Long = file.length()

                override fun readBytes(): ByteArray =
                    if (file.isFile) file.readBytes() else byteArrayOf()

                override fun inputStream(): InputStream =
                    if (file.isFile) file.inputStream() else emptyInputStream()

                override fun list(): Array<String> = file.list() ?: emptyArray()

                override fun listFiles(): Array<WebRootFile> {
                    val files: Array<File>? = file.listFiles()
                    return files?.map { child: File ->
                        child.toWebRootFile()
                    }?.toTypedArray() ?: emptyArray()
                }
            }
        }

        fun SuFile.toWebRootFile(): WebRootFile {
            val file: SuFile = this

            return object : WebRootFile {
                override val path: String = file.path
                override val canonicalPath: String
                    get() = file.canonicalPath

                override fun getCanonicalDirPath(): String =
                    file.getCanonicalDirPath()

                override fun getCanonicalFileIfChild(
                    child: String,
                ): WebRootFile? = file.getCanonicalFileIfChild(child)?.toWebRootFile()

                override val name: String
                    get() = file.name

                override fun exists(): Boolean = file.exists()

                override fun isFile(): Boolean = file.isFile()

                override fun lastModified(): Long = file.lastModified()

                override fun isDirectory(): Boolean = file.isDirectory()

                override fun length(): Long = file.length()

                override fun readBytes(): ByteArray =
                    if (file.isFile()) file.readBytes() else byteArrayOf()

                override fun inputStream(): InputStream =
                    if (file.isFile()) file.inputStream() else emptyInputStream()

                override fun list(): Array<String> = file.list()

                override fun listFiles(): Array<WebRootFile> {
                    val files: Array<SuFile> = file.listFiles()

                    return files.map { child: SuFile ->
                        child.toWebRootFile()
                    }.toTypedArray()
                }
            }
        }

        fun BundleFile.toWebRootFile(): WebRootFile {
            val file: BundleFile = this

            return object : WebRootFile {
                override val path: String = file.path
                override val canonicalPath: String
                    get() = file.canonicalPath

                override fun getCanonicalDirPath(): String =
                    file.getCanonicalDirPath()

                override fun getCanonicalFileIfChild(
                    child: String,
                ): WebRootFile? {
                    val parentCanonicalPath = getCanonicalDirPath()
                    val childFile: BundleFile = file.getCanonicalFileIfChild(child)
                        ?: return null

                    val childCanonicalPath: String = childFile.canonicalPath

                    val isChild: Boolean =
                        childCanonicalPath == parentCanonicalPath ||
                                childCanonicalPath.startsWith(
                                    parentCanonicalPath.trimEnd('/') + "/"
                                )

                    return if (isChild) {
                        childFile.toWebRootFile()
                    } else {
                        null
                    }
                }

                override val name: String
                    get() = file.name

                override fun exists(): Boolean = file.exists()

                override fun isFile(): Boolean = file.isFile()

                override fun isDirectory(): Boolean = file.isDirectory()

                override fun length(): Long = file.length()

                override fun readBytes(): ByteArray =
                    if (file.isFile()) file.readBytes() else byteArrayOf()

                override fun inputStream(): InputStream =
                    if (file.isFile()) file.inputStream() else emptyInputStream()

                override fun list(): Array<String> =
                    file.list().toTypedArray()

                override fun listFiles(): Array<WebRootFile> {
                    val files: Array<BundleFile> =
                        file.listFiles().toTypedArray()

                    return files.map { child: BundleFile ->
                        child.toWebRootFile()
                    }.toTypedArray()
                }
            }
        }

        val WebRootFile.extension: String
            get() = name.substringAfterLast('.', "")

        val WebRootFile.isETagSupported get() = this.lastModified() != -1L
    }
}