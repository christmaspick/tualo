package com.example.xvideodownloader

import android.app.Application
import android.content.res.Configuration
import java.util.Locale

internal enum class Language(val tag:String) {
    EN("en"), HANS("zh-Hans"), HANT("zh-Hant");
    companion object {
        fun from(locale:Locale?):Language {
            if(locale?.language!="zh")return EN
            return when(locale.script){
                "Hant" -> HANT
                "Hans" -> HANS
                else -> if(locale.country in setOf("TW","HK","MO")) HANT else HANS
            }
        }
    }
}

class TualoApp:Application(){
    override fun onCreate(){
        super.onCreate()
        updateLanguage(resources.configuration)
    }
    override fun onConfigurationChanged(newConfig:Configuration){
        super.onConfigurationChanged(newConfig)
        updateLanguage(newConfig)
    }
}
internal fun updateLanguage(config:Configuration){
    language=Language.from(if(config.locales.isEmpty)null else config.locales[0])
}
@Volatile internal var language=Language.HANS
internal fun tr(en:String,zh:String,tw:String):String=when(language){
    Language.EN->en
    Language.HANS->zh
    Language.HANT->tw
}
