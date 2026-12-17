/** Pictures bundled in as data: URLs (build.mjs). */
declare module '*.png' {
  const url: string;
  export default url;
}

declare module 'kuromoji/src/dict/DynamicDictionaries';
declare module 'kuromoji/src/Tokenizer';
