package app.mizune.anki

/**
 * Mizune's own note type and deck, where cards go unless another note type or deck is chosen.
 * Both are made in Anki the first time they're needed. The card is after Ajatt-Tools' Japanese
 * sentences: the line on the front; on the back the line with the word's reading over it and its
 * translation, then the word with the line's audio, its pitch and meaning, the picture and where
 * the line is from. Light, and dark in Anki's night mode.
 */
object MizuneNoteType {
    const val NAME = "Mizune"
    const val DECK = "Mizune"

    /** The first field, the word, is the one Anki's duplicate check looks at. */
    val FORMAT = CardFormat(
        NAME,
        mapOf(
            "Word" to CardSource.Word,
            "Reading" to CardSource.WordFurigana,
            "Sentence" to CardSource.SentenceBold,
            "SentenceFurigana" to CardSource.SentenceFurigana,
            "Translation" to CardSource.Translation,
            "Audio" to CardSource.SentenceAudio,
            "Picture" to CardSource.Screenshot,
            "Pitch" to CardSource.PitchAccent,
            "Definition" to CardSource.ShortDefinition,
            "Source" to CardSource.Source,
            "Notes" to CardSource.None,
        ),
    )

    val fields: List<String> get() = FORMAT.fields.keys.toList()

    val templates = listOf(CardTemplate("Sentence", FRONT, BACK))

    val css: String get() = CSS

    /**
     * Makes the note type and the deck in [anki] if [noteType] and [deck] are Mizune's and it
     * hasn't got them yet. True if either was made.
     */
    fun ensure(anki: AnkiBackend, noteType: String?, deck: String?): Boolean {
        var made = false
        if (noteType == NAME && NAME !in anki.noteTypes()) {
            anki.createNoteType(NAME, fields, CSS, templates)
            made = true
        }
        if (deck == DECK && DECK !in anki.decks()) {
            anki.createDeck(DECK)
            made = true
        }
        return made
    }
}

private const val FRONT = """
<div class="mz front">
  <div class="sentence" lang="ja">{{Sentence}}</div>
</div>
"""

private const val BACK = """
<div class="mz back">
  <div class="sentence" lang="ja">{{#SentenceFurigana}}{{furigana:SentenceFurigana}}{{/SentenceFurigana}}{{^SentenceFurigana}}{{Sentence}}{{/SentenceFurigana}}</div>
  {{#Translation}}<div class="translation">{{hint:Translation}}</div>{{/Translation}}

  <hr id="answer">

  <section class="word">
    <div class="headword">
      {{#Audio}}<div class="audio">{{Audio}}</div>{{/Audio}}
      <div>
        <div class="target" lang="ja">{{#Reading}}{{kanji:Reading}}{{/Reading}}{{^Reading}}{{Word}}{{/Reading}}</div>
        <div class="reading" lang="ja">{{#Pitch}}{{Pitch}}{{/Pitch}}{{^Pitch}}{{kana:Reading}}{{/Pitch}}</div>
      </div>
    </div>
    {{#Definition}}<div class="definition">{{Definition}}</div>{{/Definition}}
  </section>

  {{#Picture}}<div class="picture">{{Picture}}</div>{{/Picture}}
  {{#Notes}}<div class="notes">{{furigana:Notes}}</div>{{/Notes}}

  <footer>
    <span class="source">{{Source}}</span>
    {{#Word}}<nav>
      <a href="https://jisho.org/search?keyword={{text:Word}}">Jisho</a>
      <a href="https://www.weblio.jp/content/{{text:Word}}">Weblio</a>
      <a href="https://www.google.com/search?tbm=isch&q={{text:Word}}">Images</a>
    </nav>{{/Word}}
  </footer>
</div>

<script>
  // Anki doesn't tell a card when its sound plays, so the play button shows it for as long as the
  // line lasts: from when the back shows (Anki plays it then) and from each click. Mizune names a
  // card's audio and picture after the line's times, so the length comes from them.
  (function () {
    var button = document.querySelector(".mz .audio .replay-button");
    if (!button) return;
    var length = 3;
    var picture = document.querySelector(".mz .picture img");
    var name = picture ? picture.getAttribute("src") || "" : "";
    var time = "(?:(\\d+)h)?(\\d+)m(\\d+)s(\\d+)ms";
    var times = new RegExp(time + "_" + time + "\\.\\w+").exec(name);
    function seconds(h, m, s, ms) {
      return Number(h || 0) * 3600 + Number(m) * 60 + Number(s) + Number(ms) / 1000;
    }
    // the line's times, and the bit of padding either side Mizune records
    if (times) length = seconds(times[5], times[6], times[7], times[8]) - seconds(times[1], times[2], times[3], times[4]) + 0.6;
    var timer;
    function play() {
      clearTimeout(timer);
      button.classList.remove("playing");
      void button.offsetWidth;
      button.classList.add("playing");
      timer = setTimeout(function () { button.classList.remove("playing"); }, length * 1000);
    }
    button.addEventListener("click", play);
    play();
  })();
</script>
"""

private const val CSS = """
/* Mizune's note type, after Ajatt-Tools' Japanese sentences. Light, and dark in Anki's night mode. */
.card {
  --panel: rgba(120, 113, 108, 0.08);
  --text: #1c1917;
  --muted: #78716c;
  --line: #e7e5e4;
  --link: #6366f1;
  --word: #db2777;
  --tint: rgba(219, 39, 119, 0.1);
  --on-word: #ffffff;
  --radius: 10px;
  --sans: "Inter", -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Hiragino Sans", "Yu Gothic UI", "Noto Sans CJK JP", sans-serif;
  --serif: "Hiragino Mincho ProN", "Yu Mincho", "YuMincho", "Noto Serif CJK JP", "Noto Serif JP", "IPAexMincho", serif;

  color: var(--text);
  font-family: var(--sans);
  font-size: 18px;
  line-height: 1.6;
  text-align: left;
}

.card.nightMode, .card.night_mode {
  --panel: rgba(255, 255, 255, 0.05);
  --text: #f5f5f4;
  --muted: #a8a29e;
  --line: #57534e;
  --link: #a5b4fc;
  --word: #f472b6;
  --tint: rgba(244, 114, 182, 0.14);
  --on-word: #1c1917;
}

.mz {
  max-width: 680px;
  margin: 0 auto;
}

.sentence {
  font-family: var(--serif);
  font-size: 32px;
  line-height: 1.9;
  text-align: center;
}

.sentence b, .sentence strong {
  color: var(--word);
  font-weight: 600;
}

.sentence ruby rt {
  font-size: 0.42em;
  color: var(--muted);
}

/*
 * Anki's hint: a link that hides itself when clicked and shows the translation after it. Here
 * both always take up the same place, so the box is as tall as the translation will be and
 * showing it moves nothing; whichever Anki has hidden is only made invisible.
 */
.translation {
  display: grid;
  margin-top: 10px;
  text-align: center;
  color: var(--muted);
}

.translation > .hint {
  grid-area: 1 / 1;
  display: flex !important;
  align-items: center;
  justify-content: center;
  border: 1px solid transparent;
  border-radius: var(--radius);
  padding: 8px 12px;
}

.translation > .hint[style*="none"] {
  visibility: hidden;
}

/* a quiet box until it's clicked */
.translation > a.hint {
  font-size: 0;
  text-decoration: none;
  border: 1px dashed var(--line);
  transition: border-color 0.2s ease, background-color 0.2s ease;
}

.translation > a.hint::after {
  content: "Show translation";
  font-size: 14px;
  color: var(--muted);
  transition: color 0.2s ease;
}

.translation > a.hint:hover { border-color: var(--link); background: var(--panel); }
.translation > a.hint:hover::after { color: var(--link); }

/* the translation, once shown, rises in where the box was */
.translation > div.hint {
  color: var(--text);
}

.translation > div.hint:not([style*="none"]) {
  animation: mz-rise 0.3s ease-out both;
}

hr {
  border: 0;
  height: 1px;
  background: var(--line);
  margin: 20px 0;
}

.word {
  background: var(--panel);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 14px 18px;
}

.headword {
  display: flex;
  align-items: center;
  gap: 14px;
}

/* the line's play button: a soft disc in the word's colour, filled in under the pointer */
.audio { flex: none; line-height: 0; }

.card .audio .replay-button {
  margin: 0;
  border-radius: 50%;
  transition: transform 0.15s ease;
}

.card .audio .replay-button svg {
  width: 44px;
  height: 44px;
  border-radius: 50%;
  background: var(--tint);
  transition: background-color 0.2s ease;
}

.card .audio .replay-button svg circle {
  fill: transparent;
  stroke: none;
}

/* the triangle smaller, its corners rounded */
.card .audio .replay-button svg path {
  fill: var(--word);
  stroke: var(--word);
  stroke-width: 9;
  stroke-linejoin: round;
  transform: scale(0.46);
  transform-origin: 35px 32px;
  transition: fill 0.2s ease, stroke 0.2s ease;
}

.card .audio .replay-button:hover svg { background: var(--word); }

.card .audio .replay-button:hover svg path {
  fill: var(--on-word);
  stroke: var(--on-word);
}

.card .audio .replay-button:active { transform: scale(0.94); }

/* while the line plays: filled in, with a ring going out from it */
.card .audio .replay-button { position: relative; }

.card .audio .replay-button.playing svg { background: var(--word); }

.card .audio .replay-button.playing svg path {
  fill: var(--on-word);
  stroke: var(--on-word);
}

.card .audio .replay-button.playing::before,
.card .audio .replay-button.playing::after {
  content: "";
  position: absolute;
  inset: 0;
  border-radius: 50%;
  border: 2px solid var(--word);
  pointer-events: none;
  animation: mz-ping 1.4s ease-out infinite;
}

.card .audio .replay-button.playing::after { animation-delay: 0.7s; }

@keyframes mz-ping {
  from { transform: scale(1); opacity: 0.6; }
  to { transform: scale(1.7); opacity: 0; }
}

.target {
  font-family: var(--serif);
  font-size: 30px;
  line-height: 1.3;
}

.reading {
  margin-top: 4px;
  font-size: 18px;
  color: var(--muted);
}

.reading .pitch_number {
  margin-left: 6px;
  padding: 1px 7px;
  border-radius: 10px;
  font-size: 12px;
  background: var(--line);
  color: var(--text);
  vertical-align: 2px;
}

.definition { margin-top: 8px; }

.picture { margin-top: 14px; }

.picture img {
  display: block;
  width: 100%;
  height: auto;
  border-radius: var(--radius);
}

.notes {
  margin-top: 14px;
  color: var(--muted);
}

footer {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 4px 16px;
  margin-top: 14px;
  font-size: 14px;
  color: var(--muted);
}

footer nav { display: flex; gap: 12px; }
footer a { color: var(--link); text-decoration: none; transition: color 0.2s ease; }
footer a:hover { text-decoration: underline; text-underline-offset: 3px; }

ruby rt { font-size: 0.45em; }

/* the front's line rises into place; on the back it stays put and the rest follows it in */
@keyframes mz-rise {
  from { opacity: 0; transform: translateY(7px); }
  to { opacity: 1; transform: none; }
}

.front .sentence,
.back > :not(.sentence) {
  animation: mz-rise 0.3s ease-out both;
}

.back > .translation { animation-delay: 0.03s; }
.back > hr { animation-delay: 0.06s; }
.back > .word { animation-delay: 0.09s; }
.back > .picture { animation-delay: 0.12s; }
.back > .notes, .back > footer { animation-delay: 0.15s; }

@media (prefers-reduced-motion: reduce) {
  .mz * { animation: none !important; transition: none !important; }
}

@media (max-width: 480px) {
  .card { font-size: 16px; }
  .sentence { font-size: 26px; }
  .target { font-size: 26px; }
}
"""
