package com.eyokompis.faceswap

import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.content.Context
import java.util.EnumSet

/** How ONNX Runtime executes the models: CPU, XNNPACK (optimised CPU kernels) or NNAPI (DSP/GPU). */
data class ExecConfig(val provider: String, val threads: Int) {
    val label get() = if (provider == "NNAPI") "NNAPI (fp16)" else "$provider, $threads threads"

    fun options(): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
        when (provider) {
            "XNNPACK" -> {
                setIntraOpNumThreads(1)
                addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
            }
            "NNAPI" -> {
                setIntraOpNumThreads(threads)
                addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
            }
            else -> setIntraOpNumThreads(threads)
        }
    }

    companion object {
        val DEFAULT = ExecConfig("CPU", 4)

        fun load(ctx: Context): ExecConfig {
            val p = ctx.getSharedPreferences("doppel", Context.MODE_PRIVATE)
            val prov = p.getString("exec_provider", null) ?: return DEFAULT
            return ExecConfig(prov, p.getInt("exec_threads", 4))
        }

        fun save(ctx: Context, c: ExecConfig) {
            ctx.getSharedPreferences("doppel", Context.MODE_PRIVATE).edit()
                .putString("exec_provider", c.provider).putInt("exec_threads", c.threads).apply()
        }
    }
}
