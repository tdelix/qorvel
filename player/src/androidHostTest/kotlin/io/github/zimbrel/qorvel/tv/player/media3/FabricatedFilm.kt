package io.github.zimbrel.qorvel.tv.player.media3

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Random

/**
 * Bench only: an MP4 of two hours, 24 pictures a second and 48 kHz sound, whose index is that of a real one, some 4.6 MB, for about 140 MB.
 * Its pictures are noise: nothing decodes them.
 */
internal object FabricatedFilm {
    private const val PICTURES = 24 * 7_200
    private const val SOUND_RATE = 48_000
    private const val PER_SOUND = 1_024
    private const val SOUNDS = SOUND_RATE.toLong() * 7_200 / PER_SOUND
    private const val PICTURE_DESCRIPTION = "000000ba737473640000000000000001000000aa61766331000000000000000100000000000000000000000000000000014000b40048000000480000000000000001154c61766336312e31392e313031206c696278323634000000000000000000000018ffff0000003061766343014d400cffe10019674d400ceca0a0cfcf80880000030008000003018078a14cb001000468ce3c80000000107061737000000001000000010000001462747274000000000001601a0001601a"
    private const val SOUND_DESCRIPTION = "0000007e7374736400000000000000010000006e6d703461000000000000000100000000000000000001001000000000bb8000000000003665736473000000000380808025000200048080801740150000000000fb580000fb580580808005118856e5000680808001020000001462747274000000000000fb580000fb58"

    private fun data(write: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private fun box(type: String, content: ByteArray): ByteArray = data {
        writeInt(content.size + 8)
        writeBytes(type)
        write(content)
    }

    private fun box(type: String, vararg inside: ByteArray): ByteArray = box(type, data { inside.forEach { write(it) } })

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun DataOutputStream.matrix() = intArrayOf(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000).forEach(::writeInt)

    private fun DataOutputStream.zeros(count: Int) = write(ByteArray(count))

    fun write(to: File, isIndexFirst: Boolean) {
        val random = Random(1)
        val pictures = IntArray(PICTURES) { if (it % 48 == 0) 6_000 + random.nextInt(2_000) else 450 + random.nextInt(200) }
        val sounds = IntArray(SOUNDS.toInt()) { 160 + random.nextInt(20) }
        // One picture, then the sound up to the next one, as a muxer lays them.
        val soundsAfter = IntArray(PICTURES)
        var given = 0L
        for (at in 0 until PICTURES) {
            val wanted = if (at == PICTURES - 1) SOUNDS else (at + 1L) * SOUNDS / PICTURES
            soundsAfter[at] = (wanted - given).toInt()
            given = wanted
        }
        val type = box("ftyp", data { writeBytes("isom"); writeInt(512); writeBytes("isomiso2avc1mp41") })
        // Its size does not depend on where the pictures are.
        val index = index(pictures, sounds, soundsAfter, 0)
        val first = type.size + (if (isIndexFirst) index.size else 0) + 8
        val placed = index(pictures, sounds, soundsAfter, first)
        BufferedOutputStream(to.outputStream(), 1 shl 20).use { file ->
            val out = DataOutputStream(file)
            out.write(type)
            if (isIndexFirst) out.write(placed)
            out.writeInt(pictures.sum() + sounds.sum() + 8)
            out.writeBytes("mdat")
            val noise = ByteArray(8_192).also(random::nextBytes)
            var sound = 0
            for (at in 0 until PICTURES) {
                out.writeInt(pictures[at] - 4)
                out.writeByte(if (at % 48 == 0) 0x65 else 0x41)
                out.write(noise, 0, pictures[at] - 5)
                repeat(soundsAfter[at]) { out.write(noise, 0, sounds[sound++]) }
            }
            if (!isIndexFirst) out.write(placed)
        }
    }

    private fun index(pictures: IntArray, sounds: IntArray, soundsAfter: IntArray, first: Int): ByteArray {
        val pictureAt = IntArray(PICTURES)
        val soundAt = IntArray(PICTURES)
        var place = first
        var sound = 0
        for (at in 0 until PICTURES) {
            pictureAt[at] = place
            place += pictures[at]
            soundAt[at] = place
            repeat(soundsAfter[at]) { place += sounds[sound++] }
        }
        val head = box("mvhd", data { writeInt(0); writeInt(0); writeInt(0); writeInt(1_000); writeInt(7_200_000); writeInt(0x10000); writeShort(0x100); zeros(10); matrix(); zeros(24); writeInt(3) })
        val picture = track(
            1, 12_288, PICTURES * 512, "vide", box("vmhd", data { writeInt(1); zeros(8) }), hex(PICTURE_DESCRIPTION),
            box("stts", data { writeInt(0); writeInt(1); writeInt(PICTURES); writeInt(512) }),
            box("stss", data { writeInt(0); writeInt(PICTURES / 48); for (at in 0 until PICTURES step 48) writeInt(at + 1) }),
            box("ctts", data { writeInt(0); writeInt(PICTURES); repeat(PICTURES) { writeInt(1); writeInt(if (it % 3 == 0) 1_536 else 0) } }),
            box("stsc", data { writeInt(0); writeInt(1); writeInt(1); writeInt(1); writeInt(1) }),
            sizes(pictures), places(pictureAt),
        )
        val runs = (0 until PICTURES).filter { it == 0 || soundsAfter[it] != soundsAfter[it - 1] }
        val heard = track(
            2, SOUND_RATE, SOUNDS.toInt() * PER_SOUND, "soun", box("smhd", data { zeros(8) }), hex(SOUND_DESCRIPTION),
            box("stts", data { writeInt(0); writeInt(1); writeInt(SOUNDS.toInt()); writeInt(PER_SOUND) }),
            box("stsc", data { writeInt(0); writeInt(runs.size); runs.forEach { writeInt(it + 1); writeInt(soundsAfter[it]); writeInt(1) } }),
            sizes(sounds), places(soundAt),
        )
        return box("moov", head, picture, heard)
    }

    private fun sizes(of: IntArray) = box("stsz", data { writeInt(0); writeInt(0); writeInt(of.size); of.forEach(::writeInt) })

    private fun places(of: IntArray) = box("stco", data { writeInt(0); writeInt(of.size); of.forEach(::writeInt) })

    private fun track(id: Int, scale: Int, length: Int, kind: String, header: ByteArray, vararg table: ByteArray): ByteArray = box(
        "trak",
        box("tkhd", data { writeInt(3); zeros(8); writeInt(id); writeInt(0); writeInt(7_200_000); zeros(8); writeShort(0); writeShort(0); writeShort(if (id == 2) 0x100 else 0); writeShort(0); matrix(); writeInt(if (id == 1) 320 shl 16 else 0); writeInt(if (id == 1) 180 shl 16 else 0) }),
        box(
            "mdia",
            box("mdhd", data { writeInt(0); zeros(8); writeInt(scale); writeInt(length); writeShort(0x55C4); writeShort(0) }),
            box("hdlr", data { zeros(8); writeBytes(kind); zeros(12); writeByte(0) }),
            box("minf", header, box("dinf", box("dref", data { writeInt(0); writeInt(1); write(box("url ", data { writeInt(1) })) })), box("stbl", *table)),
        ),
    )
}
