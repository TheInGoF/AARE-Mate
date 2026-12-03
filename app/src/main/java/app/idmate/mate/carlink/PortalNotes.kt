// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.carlink

/**
 * System L-130 (03.12.2026: "er soll auch zusätzlich speichern, was ich gedrückt habe und so, damit er ... das so weit
 * reverse engineeren kann, dass er sich in Zukunft selber verbindet"): what happens on the car Wi-Fi's login page while
 * it is open - the pages that came, what was tapped, the forms sent, the requests of the page - as lines for the log.
 *
 * Nothing typed is kept: of a field its name and kind, never its value; of an address the host and the path, of what
 * follows the "?" the names only. The lines are counted - a page cannot fill the log.
 */
internal class PortalNotes(private val out: (String) -> Unit) {
    private var said = 0
    private var requests = 0
    private val asked = HashSet<String>()

    @Synchronized
    fun add(line: String) {
        if (said >= MAX_LINES) return
        said++
        out(if (said == MAX_LINES) "(further lines of this page left out)" else line.take(MAX_CHARS))
    }

    /** A line of the page's own listener ([LISTENER]): taken as text, cleaned, marked as the page's word. */
    fun fromPage(text: String?) { if (!text.isNullOrBlank()) add("on the page: " + clean(text, MAX_CHARS)) }

    /** A request of the page: named once per method and place, pictures, styles and fonts left out. */
    @Synchronized
    fun request(method: String?, url: String, mainFrame: Boolean) {
        if (mainFrame || requests >= MAX_REQUESTS) return
        val at = place(url)
        if (STATIC.containsMatchIn(at.substringBefore(" ?"))) return
        if (!asked.add("$method $at")) return
        requests++
        add("request: ${method ?: "GET"} $at")
    }

    companion object {
        const val BRIDGE = "MateNote"
        const val MAX_LINES = 160
        const val MAX_REQUESTS = 60
        private const val MAX_CHARS = 300
        private val STATIC = Regex("\\.(png|jpe?g|gif|svg|webp|ico|css|woff2?|ttf|otf|eot|map|mp4|webm)$", RegexOption.IGNORE_CASE)

        /** Text of somebody else for a log line: one line, no control signs, cut. */
        fun clean(text: String?, max: Int): String =
            (text ?: "").replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim().take(max)

        /**
         * An address as the log names it: scheme, host and path; of the query the names without their values; long runs
         * of letters and digits in the path (keys of a session) as "…".
         */
        fun place(url: String?): String {
            val u = clean(url, 2_000)
            if (u.isEmpty()) return "-"
            val noFragment = u.substringBefore('#')
            val base = noFragment.substringBefore('?')
            val path = base.split('/').joinToString("/") { part -> if (part.length >= 20 && part.none { it == '.' } && part.any { it.isDigit() }) "…" else part }
            val names = noFragment.substringAfter('?', "").split('&').map { it.substringBefore('=') }.filter { it.isNotEmpty() }.take(12)
            return path.take(200) + if (names.isEmpty()) "" else " ?" + names.joinToString(",") { it.take(30) }
        }

        /**
         * The listener put into each loaded page: taps (what was tapped: kind, id, name, its words, where a link goes),
         * forms sent (where to, how, the fields' names and kinds), and the page's fetch/XMLHttpRequest calls with their
         * answers' codes. No value of any field leaves the page.
         */
        val LISTENER = """
(function(){
  if (window.__mateNote) return; window.__mateNote = true;
  function say(t){ try { $BRIDGE.note(String(t).slice(0,300)); } catch(e){} }
  function place(u){ try { var a=new URL(u, location.href); var n=[]; a.searchParams.forEach(function(v,k){n.push(k)}); return a.origin+a.pathname+(n.length?' ?'+n.join(','):''); } catch(e){ return '-'; } }
  function what(e){
    var s=(e.tagName||'?').toLowerCase();
    if(e.id) s+='#'+e.id;
    if(e.name) s+=' name='+e.name;
    if(e.type && s.indexOf('input')==0) s+=' type='+e.type;
    var c=(typeof e.className=='string'?e.className:'').trim(); if(c) s+=' class='+c.split(/\s+/).slice(0,3).join('.');
    var t=(s.indexOf('input')==0||s.indexOf('textarea')==0)?'':(e.innerText||e.value||e.getAttribute('aria-label')||'').replace(/\s+/g,' ').trim().slice(0,50);
    if(t) s+=' "'+t+'"';
    if(e.href) s+=' -> '+place(e.href);
    return s;
  }
  document.addEventListener('click', function(ev){
    var e=ev.target, hit=e;
    for(var i=0;i<4&&hit&&hit.parentElement;i++){ if(/^(a|button|input|label|select)$/i.test(hit.tagName)) break; hit=hit.parentElement; }
    if(!hit||!/^(a|button|input|label|select)$/i.test(hit.tagName)) hit=e;
    say('tapped '+what(hit));
  }, true);
  document.addEventListener('submit', function(ev){
    var f=ev.target, fields=[];
    for(var i=0;i<f.elements.length&&i<25;i++){ var x=f.elements[i]; if(x.name||x.id) fields.push((x.name||x.id)+':'+(x.type||x.tagName.toLowerCase())); }
    say('form sent '+(f.method||'get').toUpperCase()+' '+place(f.action||location.href)+' fields '+fields.join(','));
  }, true);
  var of=window.fetch;
  if(of) window.fetch=function(i,o){
    var u=(typeof i=='string')?i:(i&&i.url), m=((o&&o.method)||(i&&i.method)||'GET').toUpperCase();
    var p=of.apply(this,arguments);
    try { p.then(function(r){ say('fetch '+m+' '+place(u)+' answers '+r.status); }, function(e){ say('fetch '+m+' '+place(u)+' failed '+e); }); } catch(e){}
    return p;
  };
  var oo=XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open=function(m,u){
    var x=this; try { x.addEventListener('loadend', function(){ say('xhr '+String(m).toUpperCase()+' '+place(u)+' answers '+x.status); }); } catch(e){}
    return oo.apply(this,arguments);
  };
  say('listening on '+place(location.href)+' - forms '+document.forms.length+', buttons '+document.querySelectorAll('button,input[type=submit],a.btn').length);
})();
""".trimIndent()
    }
}
