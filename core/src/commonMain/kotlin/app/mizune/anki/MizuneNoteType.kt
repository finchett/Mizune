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
  --disc-from: #f472b6;
  --disc-to: #be185d;
  --glow: rgba(219, 39, 119, 0.35);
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
  --disc-from: #f9a8d4;
  --disc-to: #db2777;
  --glow: rgba(244, 114, 182, 0.3);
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

/* the line's play button: a glossy disc in the word's colour, which lifts under the pointer */
.audio { flex: none; line-height: 0; }

.card .audio .replay-button {
  margin: 0;
  border-radius: 50%;
  transition: transform 0.2s ease, filter 0.2s ease;
  filter: drop-shadow(0 3px 8px var(--glow));
}

.card .audio .replay-button svg {
  width: 44px;
  height: 44px;
  border-radius: 50%;
  background:
    radial-gradient(circle at 32% 26%, rgba(255, 255, 255, 0.45), transparent 46%),
    linear-gradient(145deg, var(--disc-from), var(--disc-to));
}

.card .audio .replay-button svg circle {
  fill: transparent;
  stroke: rgba(255, 255, 255, 0.35);
  stroke-width: 1.5;
}

.card .audio .replay-button svg path {
  fill: #fff;
  transform: scale(0.5);
  transform-origin: 35px 32px;
}

.card .audio .replay-button:hover {
  transform: translateY(-1px) scale(1.06);
  filter: drop-shadow(0 6px 14px var(--glow));
}

.card .audio .replay-button:active {
  transform: scale(0.94);
  filter: drop-shadow(0 1px 4px var(--glow));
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
  .headword {
  display: flex;
  align-items: center;
  gap: 14px;
}

/* the line's play button: a glossy disc in the word's colour, which lifts under the pointer */
.audio { flex: none; line-height: 0; }

.card .audio .replay-button {
  margin: 0;
  border-radius: 50%;
  transition: transform 0.2s ease, filter 0.2s ease;
  filter: drop-shadow(0 3px 8px var(--glow));
}

.card .audio .replay-button svg {
  width: 44px;
  height: 44px;
  border-radius: 50%;
  background:
    radial-gradient(circle at 32% 26%, rgba(255, 255, 255, 0.45), transparent 46%),
    linear-gradient(145deg, var(--disc-from), var(--disc-to));
}

.card .audio .replay-button svg circle {
  fill: transparent;
  stroke: rgba(255, 255, 255, 0.35);
  stroke-width: 1.5;
}

.card .audio .replay-button svg path {
  fill: #fff;
  transform: scale(0.5);
  transform-origin: 35px 32px;
}

.card .audio .replay-button:hover {
  transform: translateY(-1px) scale(1.06);
  filter: drop-shadow(0 6px 14px var(--glow));
}

.card .audio .replay-button:active {
  transform: scale(0.94);
  filter: drop-shadow(0 1px 4px var(--glow));
}

.target { font-size: 26px; }
}
"""
