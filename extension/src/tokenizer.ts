// Load the packaged IPADIC files directly. Kuromoji's default loader needs Node's path module.
import DynamicDictionaries from 'kuromoji/src/dict/DynamicDictionaries';
import Tokenizer from 'kuromoji/src/Tokenizer';
import { gunzipSync } from 'fflate';

async function data(name: string) {
  const response = await fetch(new URL(`./ipadic/${name}.dat.gz`, import.meta.url));
  return gunzipSync(new Uint8Array(await response.arrayBuffer()));
}

export async function loadTokenizer() {
  const dict = new DynamicDictionaries();
  const [base, check, tid, pos, map, costs, unk, unkPos, unkMap, chars, compat, invoke] = await Promise.all(
    ['base', 'check', 'tid', 'tid_pos', 'tid_map', 'cc', 'unk', 'unk_pos', 'unk_map', 'unk_char', 'unk_compat', 'unk_invoke'].map(data));
  dict.loadTrie(new Int32Array(base.buffer), new Int32Array(check.buffer));
  dict.loadTokenInfoDictionaries(tid, pos, map);
  dict.loadConnectionCosts(new Int16Array(costs.buffer));
  dict.loadUnknownDictionaries(unk, unkPos, unkMap, chars, new Uint32Array(compat.buffer), invoke);
  const tokenizer = new Tokenizer(dict);
  return (text: string) => {
    // Kotlin and the DOM use UTF-16 offsets. Kuromoji.js counts code points.
    let start = 0;
    return tokenizer.tokenize(text).map(({ surface_form, pos }: { surface_form: string; pos: string }) => {
      const token = { start, length: surface_form.length, particle: pos === '助詞' };
      start += token.length;
      return token;
    });
  };
}
