package io.github.zimbrel.qorvel.teststreams

import java.io.ByteArrayOutputStream

/** A flat colour in 8-bit YUV, each sample kept at 16 or more (no start code inside the PCM samples). */
data class Yuv(val y: Int, val u: Int, val v: Int) {
    init {
        require(listOf(y, u, v).all { it in 16..240 }) { "sample out of the video range" }
    }
}

/**
 * Hand-written H.264 Constrained Baseline: a 64x64 picture, an IDR of I_PCM macroblocks (the raw
 * colour, no transform to get wrong) and P pictures whose macroblocks are all skipped. Annex B access
 * units, each led by an access unit delimiter; SPS and PPS before every IDR. The same in [WIDE], where the raw colour would weigh more
 * than a decoder takes: its macroblocks have no colour of their own, which makes the picture grey.
 */
internal object H264TestVideo {
    const val WIDTH = 64
    const val HEIGHT = 64

    /** The size of a picture, a multiple of 16 both ways, and the level it needs. */
    private class Size(width: Int, height: Int, val levelIdc: Int) {
        val widthInMbs = width / 16
        val heightInMbs = height / 16
        val mbCount = widthInMbs * heightInMbs
    }

    private val SMALL = Size(WIDTH, HEIGHT, levelIdc = 30)
    private val WIDE = Size(1280, 720, levelIdc = 31)
    private const val LOG2_MAX_FRAME_NUM = 8
    const val FRAME_RATE = 25

    private const val NAL_SLICE = 1
    private const val NAL_IDR = 5
    private const val NAL_SPS = 7
    private const val NAL_PPS = 8
    private const val NAL_AUD = 9

    private const val SLICE_P = 5
    private const val SLICE_I = 7
    private const val MB_TYPE_I_PCM = 25

    /** Predicted from the mean of what is around it, 128 at the edges, and nothing coded on top. */
    private const val MB_TYPE_I_16X16_DC = 3

    /** The access unit of picture [indexInGop] of a group that starts with an IDR ([indexInGop] 0). */
    fun accessUnit(indexInGop: Int, idrPicId: Int, colour: Yuv): ByteArray = accessUnit(SMALL, indexInGop, idrPicId) { raw(colour) }

    /** The same of a grey picture of 1280 by 720. */
    fun wideAccessUnit(indexInGop: Int, idrPicId: Int): ByteArray = accessUnit(WIDE, indexInGop, idrPicId) {
        ue(MB_TYPE_I_16X16_DC)
            .ue(0) // intra_chroma_pred_mode: DC
            .se(0) // mb_qp_delta
            .flag(true) // coeff_token of Intra16x16DCLevel: none
    }

    private fun accessUnit(size: Size, indexInGop: Int, idrPicId: Int, macroblock: BitWriter.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        val idr = indexInGop == 0
        // primary_pic_type: 0 = I only, 1 = I and P
        out.nal(0, NAL_AUD, BitWriter().bits(if (idr) 0 else 1, 3).trailingBits().toByteArray())
        if (idr) {
            out.nal(3, NAL_SPS, sps(size))
            out.nal(3, NAL_PPS, pps())
            out.nal(3, NAL_IDR, idrSlice(size, idrPicId, macroblock))
        } else {
            out.nal(2, NAL_SLICE, skippedSlice(size, indexInGop))
        }
        return out.toByteArray()
    }

    private fun sps(size: Size): ByteArray = BitWriter()
        .bits(66, 8) // profile_idc: Baseline
        .bits(0xC0, 8) // constraint_set0 and constraint_set1: Constrained Baseline
        .bits(size.levelIdc, 8) // level_idc
        .ue(0) // seq_parameter_set_id
        .ue(LOG2_MAX_FRAME_NUM - 4)
        .ue(2) // pic_order_cnt_type 2: output order is decoding order
        .ue(1) // max_num_ref_frames
        .flag(false) // gaps_in_frame_num_value_allowed_flag
        .ue(size.widthInMbs - 1)
        .ue(size.heightInMbs - 1)
        .flag(true) // frame_mbs_only_flag
        .flag(true) // direct_8x8_inference_flag
        .flag(false) // frame_cropping_flag
        .flag(true) // vui_parameters_present_flag
        .flag(false).flag(false).flag(false).flag(false) // aspect ratio, overscan, signal type, chroma location
        .flag(true).bits(1L, 32).bits(2L * FRAME_RATE, 32).flag(true) // timing: 25 frames per second, fixed
        .flag(false).flag(false).flag(false) // NAL HRD, VCL HRD, pic_struct
        .flag(true) // bitstream_restriction_flag: no reordering, one frame buffered, so no output delay
        .flag(true).ue(0).ue(0).ue(16).ue(16).ue(0).ue(1)
        .trailingBits()
        .toByteArray()

    private fun pps(): ByteArray = BitWriter()
        .ue(0).ue(0) // pic_parameter_set_id, seq_parameter_set_id
        .flag(false) // entropy_coding_mode_flag: CAVLC
        .flag(false) // bottom_field_pic_order_in_frame_present_flag
        .ue(0) // num_slice_groups_minus1
        .ue(0).ue(0) // num_ref_idx_l0/l1_default_active_minus1
        .flag(false).bits(0, 2) // weighted prediction
        .se(0).se(0).se(0) // pic_init_qp, pic_init_qs, chroma_qp_index_offset
        .flag(false) // deblocking_filter_control_present_flag
        .flag(false) // constrained_intra_pred_flag
        .flag(false) // redundant_pic_cnt_present_flag
        .trailingBits()
        .toByteArray()

    private fun idrSlice(size: Size, idrPicId: Int, macroblock: BitWriter.() -> Unit): ByteArray {
        val writer = BitWriter()
            .ue(0) // first_mb_in_slice
            .ue(SLICE_I)
            .ue(0) // pic_parameter_set_id
            .bits(0, LOG2_MAX_FRAME_NUM) // frame_num
            .ue(idrPicId)
            .flag(false).flag(false) // no_output_of_prior_pics_flag, long_term_reference_flag
            .se(0) // slice_qp_delta
        repeat(size.mbCount) { writer.macroblock() }
        return writer.trailingBits().toByteArray()
    }

    private fun BitWriter.raw(colour: Yuv) {
        val chroma = ByteArray(64)
        ue(MB_TYPE_I_PCM).alignWithZeros()
            .bytes(ByteArray(256) { colour.y.toByte() })
            .bytes(chroma.apply { fill(colour.u.toByte()) })
            .bytes(chroma.apply { fill(colour.v.toByte()) })
    }

    private fun skippedSlice(size: Size, frameNum: Int): ByteArray = BitWriter()
        .ue(0) // first_mb_in_slice
        .ue(SLICE_P)
        .ue(0) // pic_parameter_set_id
        .bits(frameNum % (1 shl LOG2_MAX_FRAME_NUM), LOG2_MAX_FRAME_NUM)
        .flag(false) // num_ref_idx_active_override_flag
        .flag(false) // ref_pic_list_modification_flag_l0
        .flag(false) // adaptive_ref_pic_marking_mode_flag (reference picture: type 2 order forbids two non-reference ones in a row)
        .se(0) // slice_qp_delta
        .ue(size.mbCount) // mb_skip_run: every macroblock copies the reference
        .trailingBits()
        .toByteArray()

    /** Writes one Annex B NAL unit, with the emulation prevention bytes the payload needs. */
    private fun ByteArrayOutputStream.nal(refIdc: Int, type: Int, rbsp: ByteArray) {
        write(byteArrayOf(0, 0, 0, 1))
        write((refIdc shl 5) or type)
        var zeros = 0
        rbsp.forEach { byte ->
            val value = byte.toInt() and 0xFF
            if (zeros >= 2 && value <= 3) {
                write(3)
                zeros = 0
            }
            write(value)
            zeros = if (value == 0) zeros + 1 else 0
        }
    }
}
