// A lookup's entries as the app's dictionary panel draws them (Panels.kt): the word and its
// reading, how it was deinflected, frequencies and pitch, then each dictionary's senses. The
// popup over the video and the study panel both draw them here.
import { tr } from '../language';
import { Entry, LookupResult } from '../shared';
import { glossaryText, renderGlossary } from './glossary';
import { h } from '../dom';
import { SaveButtons, SaveDot } from './simple-view';

export interface EntryActions {
  add(entry: Entry): void;
  remove(entry: Entry): void;
}

export interface LookupMessages {
  noDictionaries: string;
  noLocalDictionaries: string;
  nothingFound: string;
}

export type Shown = LookupResult | 'noDictionaries' | 'noLocalDictionaries';

/** Fills [box] with [result], keeping where it was scrolled to. */
export function renderLookup(
  box: HTMLElement,
  result: Shown,
  messages: LookupMessages,
  isAdded: (entry: Entry) => boolean,
  cardsOn: boolean,
  busy: boolean,
  actions: EntryActions,
) {
  const scroll = box.scrollTop;
  if (result === 'noDictionaries' || result === 'noLocalDictionaries') {
    box.replaceChildren(h('div', 'message', tr(messages[result])));
    return;
  }
  if (!result.entries.length) {
    box.replaceChildren(h('div', 'message', tr(messages.nothingFound)));
    return;
  }
  // each entry's Save word kept from one drawing to the next, so one going into Anki moves
  let saves = kept.get(box);
  if (!saves) kept.set(box, (saves = new SaveButtons((state) => new SaveDot(state))));
  const drawn = new Set<SaveDot>();
  box.replaceChildren(...result.entries.map((entry) => {
    const dot = cardsOn ? saves.for(entry, {
      added: isAdded(entry),
      enabled: !busy,
      add: () => actions.add(entry),
      remove: () => actions.remove(entry),
    }) : null;
    if (dot) drawn.add(dot);
    return term(entry, dot);
  }));
  saves.keepOnly(drawn);
  box.scrollTop = scroll;
}

const kept = new WeakMap<HTMLElement, SaveButtons<SaveDot>>();

function term(entry: Entry, dot: SaveDot | null): HTMLElement {
  const term = h('div', 'term');
  const head = h('div', 'head');
  const words = h('div', 'words');
  if (entry.reading !== entry.expression) words.append(h('div', 'reading', entry.reading));
  words.append(h('div', 'expression', entry.expression));
  head.append(words);
  if (dot) head.append(dot.element);
  term.append(head);

  if (entry.reasons.length || entry.frequencies.length || entry.pitch.length) {
    const row = h('div', 'row');
    if (entry.reasons.length) row.append(h('span', 'reasons', '« ' + entry.reasons.map((reason) => tr(reason)).join(' « ')));
    entry.frequencies.forEach((f) => row.append(h('span', 'chip tertiary', `${f.dictionary} ${f.display}`)));
    if (entry.pitch.length) row.append(h('span', 'chip primary', tr('pitch ') + entry.pitch.map((p) => `[${p}]`).join(' ')));
    term.append(row);
  }

  // one heading per dictionary, as the app
  const byDictionary = new Map<string, Entry['definitions']>();
  for (const d of entry.definitions) byDictionary.set(d.dictionary, [...(byDictionary.get(d.dictionary) ?? []), d]);
  for (const [title, definitions] of byDictionary) {
    const block = h('div', 'dictionary');
    const tags = h('div', 'row');
    tags.append(h('span', 'chip primary', title));
    const wordTags = [...new Set(definitions.flatMap((d) => d.termTags.split(' ')).filter(Boolean))];
    wordTags.forEach((t) => tags.append(h('span', 'chip tertiary', t)));
    block.append(tags);
    const isForms = (d: Entry['definitions'][number]) => d.definitionTags.split(' ').includes('forms');
    const senses = definitions.filter((d) => !isForms(d));
    senses.forEach((definition, index) => {
      const sense = h('div', 'sense');
      if (senses.length > 1) sense.append(h('span', 'number', String(index + 1)));
      const body = h('div', 'body');
      body.lang = '';
      body.dir = 'auto';
      const senseTags = [...new Set(definition.definitionTags.split(' ').filter((t) => t && !/^\d+$/.test(t)))];
      if (senseTags.length) {
        const row = h('div', 'row');
        senseTags.forEach((t) => row.append(h('span', 'chip secondary', t)));
        body.append(row);
      }
      body.append(renderGlossary(definition.glossary));
      sense.append(body);
      block.append(sense);
    });
    definitions.filter(isForms).forEach((d) => {
      const forms = glossaryText(d.glossary).split('\n').map((l) => l.replace(/^\d+\.\s*/, '').trim()).filter(Boolean);
      block.append(h('div', 'forms', tr('Other forms: ') + forms.join('、')));
    });
    term.append(block);
  }
  return term;
}
