package com.example.xvideodownloader

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class AudioExtractionTest {
    @Test fun extractAndProbe() {
        assumeTrue(File("/usr/bin/ffmpeg").canExecute() && File("/usr/bin/ffprobe").canExecute())
        val dir = Files.createTempDirectory("audio-extraction").toFile()
        fun run(cmd:List<String>,ok:Boolean=true):String {
            val p = ProcessBuilder(cmd).directory(dir).redirectErrorStream(true).start()
            val text=p.inputStream.bufferedReader().readText()
            assertEquals(text,ok,p.waitFor()==0)
            return text.trim()
        }
        try {
            val source=listOf("ffmpeg","-v","error","-f","lavfi","-i","color=black:s=64x64:d=1")
            run(source+listOf("-f","lavfi","-i","anullsrc=r=44100:cl=stereo:d=1","-c:v","mpeg4","-c:a","aac","clip.mp4"))
            File(dir,"clip.mp4").copyTo(File(dir,"source.bin"))
            val codecs=mapOf(AudioFormat.MP3 to "mp3", AudioFormat.M4A to "aac",AudioFormat.WAV to "pcm_s16le")
            for ((format,codec) in codecs){
                val output="out."+format.extension
                run(listOf("ffmpeg")+format.arguments("source.bin",output))
                val actual=run(listOf("ffprobe","-v","error","-show_entries","stream=codec_name,codec_type","-of","csv=p=0",output))
                assertEquals("$codec,audio",actual)
            }
            run(source+listOf("-c:v","mpeg4","silent.mp4"))
            val error=run(listOf("ffmpeg")+AudioFormat.MP3.arguments("silent.mp4","none.mp3"),false)
            assertTrue(error,error.contains("matches no streams"))
        }finally{dir.deleteRecursively()}
    }
}
