package com.authorityclosers.salesxray;

import android.speech.SpeechRecognizer;
import java.util.Locale;

/**
 * Speak your question to Ask Dipak inside the app (owner, 15 Dec 2026: "microphone ka chalu kar do").
 * Android System WebView has no working Web Speech, so the app gives Sales X-Ray's pages a small
 * window.SpeechRecognition that speaks to Android's own speech recogniser over the SXSpeech channel
 * (Speech). The page's code is the same as in Chrome: it gets the words, the seller reviews them in the
 * question box, and nothing is sent until the seller taps Send. Plain Java, for JVM tests.
 */
final class SpeechRules {

    /** The JS object the page posts to: its own channel, so it never takes the SXPhone replies. */
    static final String CHANNEL = "SXSpeech";

    static final String DEFAULT_LANGUAGE = "hi-IN";

    /** Shown once, before Android's own microphone question. */
    static final String EXPLAINER_TITLE = "Speak your question to Dipak";
    static final String EXPLAINER =
        "Sales X-Ray uses the microphone only while the mic in Ask Dipak is on, to turn what you say into "
            + "text in the question box. Android's speech service writes the words; Sales X-Ray does not "
            + "record or keep the audio. You read the words, change them if you like, and nothing is sent "
            + "until you tap Send.";
    static final String BLOCKED =
        "The microphone is off for Sales X-Ray. To speak your questions, open Settings, tap Permissions, "
            + "then Microphone, and choose Allow only while using the app. You can always type instead.";

    private SpeechRules() {}

    /** A BCP-47 tag Android's recogniser takes: the page's language, else Hindi (Hinglish comes out too). */
    static String language(String asked) {
        String tag = asked == null ? "" : asked.trim().replace('_', '-');
        if (!tag.matches("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*")) return DEFAULT_LANGUAGE;
        String[] parts = tag.split("-");
        StringBuilder out = new StringBuilder(parts[0].toLowerCase(Locale.ROOT));
        for (int i = 1; i < parts.length; i++) {
            out.append('-').append(parts[i].length() == 2 ? parts[i].toUpperCase(Locale.ROOT) : parts[i]);
        }
        return out.toString();
    }

    /** Android's error, as the Web Speech error name the page already knows. */
    static String error(int code) {
        switch (code) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "no-speech";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "not-allowed";
            case SpeechRecognizer.ERROR_AUDIO:
                return "audio-capture";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
                return "network";
            case 12: // ERROR_LANGUAGE_NOT_SUPPORTED (API 31)
            case 13: // ERROR_LANGUAGE_UNAVAILABLE (API 31)
                return "language-not-supported";
            case SpeechRecognizer.ERROR_CLIENT:
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "aborted";
            default:
                return "service-not-allowed";
        }
    }

    /**
     * The error the page hears, or null to just end. Silence or a cancelled start is not a failure: the
     * mic simply turns off, and the page never says the microphone was declined.
     */
    static String shown(String code) {
        return "no-speech".equals(code) || "aborted".equals(code) ? null : code;
    }

    /**
     * window.SpeechRecognition and webkitSpeechRecognition, before the page's own scripts, on our hosts
     * only. One recogniser at a time; events from an older start are dropped (each start has a session).
     */
    static String script() {
        return "(function(){if(window.__sxSpeech)return;var current=null,n=0;"
            // The channel object may arrive after this script: it is looked up at each use.
            + "function chan(){var c=window." + CHANNEL + ";if(c&&!c.__sx){c.__sx=1;c.onmessage=onmsg}return c}"
            + "function post(m){var c=chan();if(!c)return false;try{c.postMessage(JSON.stringify(m));return true}catch(e){return false}}"
            + "function fire(r,type,ev){ev=ev||{};ev.type=type;var h=r[\"on\"+type];"
            + "try{if(typeof h===\"function\")h.call(r,ev)}catch(e){setTimeout(function(){throw e})}"
            + "var l=(r._l&&r._l[type])||[];for(var i=0;i<l.length;i++){try{l[i].call(r,ev)}catch(e){}}}"
            + "function onmsg(e){var m;try{m=JSON.parse(e.data)}catch(x){return}"
            + "var r=current;if(!r||m.session!==r._s)return;"
            + "if(m.type===\"start\"){fire(r,\"start\");fire(r,\"audiostart\")}"
            + "else if(m.type===\"speechstart\"){fire(r,\"speechstart\")}"
            + "else if(m.type===\"result\"){var alt={transcript:String(m.text||\"\"),confidence:1};"
            + "var res=[alt];res.isFinal=true;res.item=function(i){return res[i]};"
            + "var list=[res];list.item=function(i){return list[i]};fire(r,\"result\",{results:list,resultIndex:0})}"
            + "else if(m.type===\"error\"){fire(r,\"error\",{error:String(m.code||\"aborted\"),message:\"\"})}"
            + "else if(m.type===\"end\"){current=null;fire(r,\"end\")}}"
            + "function Rec(){this.lang=\"\";this.continuous=false;this.interimResults=false;this.maxAlternatives=1;"
            + "this.onstart=this.onaudiostart=this.onspeechstart=this.onresult=this.onerror=this.onend=null;this._l={}}"
            + "Rec.prototype.addEventListener=function(t,f){(this._l[t]=this._l[t]||[]).push(f)};"
            + "Rec.prototype.removeEventListener=function(t,f){var l=this._l[t]||[];var i=l.indexOf(f);if(i>=0)l.splice(i,1)};"
            + "Rec.prototype.start=function(){if(current===this)throw new DOMException(\"already started\",\"InvalidStateError\");"
            + "if(current)current.abort();this._s=\"s\"+(++n)+\"-\"+Date.now();current=this;"
            + "if(!post({cmd:\"start\",session:this._s,lang:this.lang||document.documentElement.lang||\"\"})){var self=this;current=null;"
            + "setTimeout(function(){fire(self,\"error\",{error:\"service-not-allowed\",message:\"\"});fire(self,\"end\")},0)}};"
            + "Rec.prototype.stop=function(){if(current===this)post({cmd:\"stop\",session:this._s})};"
            + "Rec.prototype.abort=function(){if(current!==this)return;post({cmd:\"abort\",session:this._s});current=null;"
            + "var self=this;setTimeout(function(){fire(self,\"end\")},0)};"
            + "window.__sxSpeech=true;window.SpeechRecognition=Rec;window.webkitSpeechRecognition=Rec})();";
    }
}
