// Keep note ids and the incremental deck cache here. Only the two word sets go to the dictionary.
import { LocalAnki } from '../../core/build/dist/js/productionLibrary/Mizune-core.mjs';

const anki = new LocalAnki();
self.onmessage = ({ data: { message, port } }) => {
  try {
    const reply = JSON.parse(anki.handle(JSON.stringify(message)));
    const words = message.type === 'refreshDeck' ? { all: anki.all(), known: anki.known() } : undefined;
    port.postMessage({ reply, words });
  } catch (error) {
    port.postMessage({ reply: { type: 'error', message: String(error) } });
  }
};
