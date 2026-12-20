package com.universalfileviewer.core.signatures

import com.universalfileviewer.core.signatures.SignatureValidators as V

/**
 * Magic-number rules. Variable offsets, masks and multi-part patterns are supported; every rule
 * that can be validated structurally has a validator. Container formats that cannot be told
 * apart from the first bytes (ZIP-based documents, OLE2 documents, Ogg/Matroska flavours) get
 * a generic rule here and are refined later by `FormatRefiner`.
 */
object SignatureDatabase {

    private fun ascii(s: String): ByteArray = s.toByteArray(Charsets.ISO_8859_1)
    private fun bytes(vararg v: Int): ByteArray = ByteArray(v.size) { v[it].toByte() }

    private fun at(offset: Int, s: String) = SignaturePart(offset, ascii(s))
    private fun at(offset: Int, b: ByteArray, mask: ByteArray? = null) = SignaturePart(offset, b, mask)

    private fun rule(formatId: String, vararg parts: SignaturePart, validator: HeaderValidator? = null, weak: Boolean = false) =
        SignatureRule(formatId, parts.toList(), validator, weak)

    private fun ftyp(formatId: String, brand: String) = rule(formatId, at(4, "ftyp"), at(8, brand))

    val rules: List<SignatureRule> = buildList {
        // ---- images ----
        add(rule("png", at(0, bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)), validator = V.png))
        add(rule("jpeg", at(0, bytes(0xFF, 0xD8, 0xFF)), validator = V.jpeg))
        add(rule("gif", at(0, "GIF87a"), validator = V.gif))
        add(rule("gif", at(0, "GIF89a"), validator = V.gif))
        add(rule("webp", at(0, "RIFF"), at(8, "WEBP")))
        add(rule("bmp", at(0, "BM"), validator = V.bmp))
        add(rule("tiff", at(0, bytes(0x49, 0x49, 0x2A, 0x00)), validator = V.tiff))
        add(rule("tiff", at(0, bytes(0x4D, 0x4D, 0x00, 0x2A)), validator = V.tiff))
        add(rule("ico", at(0, bytes(0x00, 0x00, 0x01, 0x00)), validator = V.ico, weak = true))
        add(ftyp("heic", "heic")); add(ftyp("heic", "heix")); add(ftyp("heic", "hevc"))
        add(ftyp("heic", "heim")); add(ftyp("heic", "heis"))
        add(ftyp("heif", "mif1")); add(ftyp("heif", "msf1"))
        add(ftyp("avif", "avif")); add(ftyp("avif", "avis"))

        // ---- documents ----
        add(rule("pdf", SignaturePart(0, ascii("%PDF-"), window = 1024), validator = V.pdf))
        add(rule("rtf", at(0, "{\\rtf"), validator = V.rtf))
        add(rule("ole2", at(0, bytes(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1)), validator = V.ole2))

        // ---- audio ----
        add(rule("wav", at(0, "RIFF"), at(8, "WAVE")))
        add(rule("aiff", at(0, "FORM"), at(8, "AIFF")))
        add(rule("aiff", at(0, "FORM"), at(8, "AIFC")))
        add(rule("flac", at(0, "fLaC"), validator = V.flac))
        add(rule("ogg", at(0, "OggS"), validator = V.ogg))
        add(rule("mp3", at(0, "ID3"), validator = V.id3))
        add(rule("mp3", at(0, bytes(0xFF, 0xE0), mask = bytes(0xFF, 0xE0)), validator = V.mpegAudioFrame))
        add(rule("aac", at(0, bytes(0xFF, 0xF0), mask = bytes(0xFF, 0xF6)), validator = V.aacAdts))
        add(rule("midi", at(0, "MThd"), validator = V.midi))
        add(ftyp("m4a", "M4A ")); add(ftyp("m4a", "M4B "))

        // ---- video ----
        add(rule("avi", at(0, "RIFF"), at(8, "AVI ")))
        add(ftyp("mp4", "isom")); add(ftyp("mp4", "iso2")); add(ftyp("mp4", "mp41"))
        add(ftyp("mp4", "mp42")); add(ftyp("mp4", "avc1")); add(ftyp("mp4", "dash")); add(ftyp("mp4", "M4V "))
        add(ftyp("mov", "qt  "))
        add(rule("3gp", at(4, "ftyp"), at(8, "3gp")))
        add(rule("3gp", at(4, "ftyp"), at(8, "3g2")))
        add(rule("mkv", at(0, bytes(0x1A, 0x45, 0xDF, 0xA3))))          // EBML; refined to WebM later
        add(rule("mpeg", at(0, bytes(0x00, 0x00, 0x01, 0xBA))))
        add(rule("mpeg", at(0, bytes(0x00, 0x00, 0x01, 0xB3))))

        // ---- archives ----
        add(rule("zip", at(0, bytes(0x50, 0x4B, 0x03, 0x04)), validator = V.zip))
        add(rule("zip", at(0, bytes(0x50, 0x4B, 0x05, 0x06)), validator = V.zip))
        add(rule("zip", at(0, bytes(0x50, 0x4B, 0x07, 0x08)), validator = V.zip))
        add(rule("rar", at(0, bytes(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00))))        // RAR 1.5 - 4.x
        add(rule("rar", at(0, bytes(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00))))  // RAR 5+
        add(rule("7z", at(0, bytes(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C)), validator = V.sevenZip))
        add(rule("tar", at(257, "ustar"), validator = V.tarUstar))
        add(rule("gz", at(0, bytes(0x1F, 0x8B, 0x08)), validator = V.gzip))
        add(rule("bz2", at(0, "BZh"), validator = V.bzip2))
        add(rule("xz", at(0, bytes(0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00))))

        // ---- executables and system formats ----
        add(rule("elf", at(0, bytes(0x7F, 0x45, 0x4C, 0x46)), validator = V.elf))
        add(rule("pe", at(0, "MZ"), validator = V.pe))
        add(rule("class", at(0, bytes(0xCA, 0xFE, 0xBA, 0xBE)), validator = V.javaClass))
        add(rule("macho", at(0, bytes(0xCA, 0xFE, 0xBA, 0xBE)), validator = V.machoFat))
        add(rule("macho", at(0, bytes(0xFE, 0xED, 0xFA, 0xCE))))
        add(rule("macho", at(0, bytes(0xFE, 0xED, 0xFA, 0xCF))))
        add(rule("macho", at(0, bytes(0xCE, 0xFA, 0xED, 0xFE))))
        add(rule("macho", at(0, bytes(0xCF, 0xFA, 0xED, 0xFE))))
        add(rule("dex", at(0, "dex\n"), validator = V.dex))
        add(rule("wasm", at(0, bytes(0x00, 0x61, 0x73, 0x6D)), validator = V.wasm))

        // ---- 3D ----
        add(rule("glb", at(0, "glTF"), validator = V.glb))
        add(rule("fbx", at(0, "Kaydara FBX Binary  \u0000")))
        add(rule("ply", at(0, "ply\n"), validator = V.ply))
        add(rule("ply", at(0, "ply\r\n"), validator = V.ply))

        // ---- databases ----
        add(rule("sqlite", at(0, "SQLite format 3\u0000"), validator = V.sqlite))
    }

    /** Longest offset+length any rule needs; the analyzer always reads at least this much. */
    val maxRequiredBytes: Int = rules.maxOf { r -> r.parts.maxOf { it.offset + it.window + it.length } }
}
