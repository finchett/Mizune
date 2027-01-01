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

    /** The label can arrive in a browser message. Only plain text belongs in this CSS string. */
    fun css(translationHint: String): String {
        if (translationHint.isBlank() || translationHint.length > 128) return CSS
        val label = buildString {
            for (c in translationHint) {
                // A preview also embeds the stylesheet in HTML, so escape '<' as well.
                if (c == '"' || c == '\\' || c == '<' || c.isISOControl()) {
                    append('\\').append(c.code.toString(16)).append(' ')
                } else append(c)
            }
        }
        return CSS.replace(DEFAULT_HINT, label)
    }

    /**
     * Makes the note type and the deck in [anki] if [noteType] and [deck] are Mizune's and it
     * hasn't got them yet. True if either was made.
     */
    fun ensure(anki: AnkiBackend, noteType: String?, deck: String?, translationHint: String = DEFAULT_HINT): Boolean {
        var made = false
        if (noteType == NAME && NAME !in anki.noteTypes()) {
            anki.createNoteType(NAME, fields, css(translationHint), templates)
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

  <div class="answer">
  <section class="word">
    <div class="headword">
      <div>
        <div class="target" lang="ja">{{#Reading}}{{kanji:Reading}}{{/Reading}}{{^Reading}}{{Word}}{{/Reading}}</div>
        <div class="reading" lang="ja">{{#Pitch}}{{Pitch}}{{/Pitch}}{{^Pitch}}{{kana:Reading}}{{/Pitch}}</div>
      </div>
      {{#Audio}}<div class="audio">{{Audio}}</div>{{/Audio}}
    </div>
    {{#Definition}}<div class="definition">{{Definition}}</div>{{/Definition}}
  </section>

  {{#Picture}}<div class="picture">{{Picture}}</div>{{/Picture}}
  </div>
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

private const val DEFAULT_HINT = "Show translation"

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

/*
 * The card keeps to Anki's window: in a short one it narrows, so the picture (the tallest part)
 * stays under about half the window and every part keeps the same width.
 */
.mz {
  max-width: min(680px, max(320px, 80vh));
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
  padding: 6px 12px;
}

.translation > .hint[style*="none"] {
  visibility: hidden;
}

/* a small quiet pill until it's clicked */
.translation > a.hint {
  justify-self: center;
  align-self: center;
  padding: 6px 16px;
  font-size: 0;
  text-decoration: none;
  border-radius: 999px;
  background: var(--panel);
  transition: background-color 0.2s ease;
}

.translation > a.hint::after {
  content: "$DEFAULT_HINT";
  font-size: 14px;
  color: var(--muted);
  transition: color 0.2s ease;
}

.translation > a.hint:hover { background: var(--tint); }
.translation > a.hint:hover::after { color: var(--word); }

/* the translation, once shown, rises in where the box was */
.translation > div.hint {
  color: var(--text);
}

.translation > div.hint:not([style*="none"]) {
  animation: mz-rise 0.3s ease-out both;
}

/* Anki scrolls a long back to here, so it stays, unseen: the answer's card starts the answer */
hr {
  border: 0;
  height: 0;
  margin: 0;
}

/* the answer is one card: the word and what it means, then the picture to the card's edges */
.answer {
  margin-top: 14px;
  overflow: hidden;
  border-radius: var(--radius);
  background: var(--panel);
}

.word { padding: 16px; }

/* the play button sits level with the word, as far from the card's top as from its side */
.headword {
  display: flex;
  align-items: flex-start;
  gap: 14px;
}

/*
 * The line's play button, a tinted circle. Anki's own icon is swapped for one drawn here:
 * three bars side by side, cut to a triangle. While the line plays the cut opens out and the
 * bars bounce, as a sound playing.
 */
.audio { flex: none; margin-left: auto; line-height: 0; }

.card .audio .replay-button {
  display: inline-grid;
  place-items: center;
  width: 40px;
  height: 40px;
  margin: 0;
  border-radius: 50%;
  color: var(--word);
  background: var(--tint);
  transition: background-color 0.2s ease, color 0.2s ease, transform 0.15s ease;
}

/* (whatever Anki puts in it: its icon alone on a computer, in AnkiDroid a padded span round the
   icon, which left in would take a row under the one drawn here and push that up) */
.card .audio .replay-button > * { display: none; }

.card .audio .replay-button::before {
  content: "";
  width: 14px;
  height: 14px;
  margin-left: 3px;
  background-image: linear-gradient(currentColor, currentColor), linear-gradient(currentColor, currentColor), linear-gradient(currentColor, currentColor);
  background-repeat: no-repeat;
  background-position: 0% 50%, 50% 50%, 100% 50%;
  /* (each bar well over the next: only just touching, a phone's screen shows the join as a pale line down the triangle) */
  background-size: 40% 100%, 40% 100%, 40% 100%;
  clip-path: polygon(0% 0%, 100% 50%, 100% 50%, 0% 100%);
  transition: clip-path 0.25s ease, margin 0.25s ease, background-size 0.25s ease;
}

.card .audio .replay-button:hover,
.card .audio .replay-button.playing {
  color: var(--on-word);
  background: var(--word);
}

.card .audio .replay-button:active { transform: scale(0.92); }

.card .audio .replay-button.playing::before {
  margin-left: 0;
  clip-path: polygon(0% 0%, 100% 0%, 100% 100%, 0% 100%);
  background-size: 22% 55%, 22% 100%, 22% 70%;
  animation: mz-bars 0.9s ease-in-out 0.2s infinite;
}

@keyframes mz-bars {
  0%, 100% { background-size: 22% 55%, 22% 100%, 22% 70%; }
  25% { background-size: 22% 100%, 22% 45%, 22% 85%; }
  50% { background-size: 22% 35%, 22% 80%, 22% 40%; }
  75% { background-size: 22% 80%, 22% 60%, 22% 100%; }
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

.picture img {
  display: block;
  width: 100%;
  height: auto;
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
.back > .answer { animation-delay: 0.08s; }
.back > .notes, .back > footer { animation-delay: 0.14s; }

@media (prefers-reduced-motion: reduce) {
  .mz * { animation: none !important; transition: none !important; }
}

/* a short Anki window: smaller type and gaps, so more of the back fits without scrolling */
@media (max-height: 640px) {
  .sentence { font-size: 26px; line-height: 1.75; }
  .target { font-size: 26px; }
  .answer, .notes, footer { margin-top: 10px; }
}

@media (max-width: 480px) {
  .card { font-size: 16px; }
  .sentence { font-size: 26px; }
  .target { font-size: 26px; }
}
"""
