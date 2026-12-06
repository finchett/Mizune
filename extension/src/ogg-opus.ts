// A line's audio, cut from what the tab played, as Ogg Opus: the browser's Opus encoder
// (WebCodecs) and Ogg's pages around its packets (RFC 7845). Ogg is what cards take as it is.

/** [samples], mono at [sampleRate] (48 kHz, Opus's own), as an Ogg Opus file. */
export async function oggOpus(samples: Float32Array, sampleRate: number): Promise<Uint8Array> {
  const packets: { data: Uint8Array; samples: number }[] = [];
  let preSkip = 312;
  let failed: unknown = null;
  const encoder = new AudioEncoder({
    output: (chunk, meta) => {
      const data = new Uint8Array(chunk.byteLength);
      chunk.copyTo(data);
      packets.push({ data, samples: Math.round(((chunk.duration ?? 20_000) * 48_000) / 1e6) });
      const head = meta?.decoderConfig?.description;
      if (head) {
        const bytes = ArrayBuffer.isView(head) ? new Uint8Array(head.buffer, head.byteOffset, head.byteLength) : new Uint8Array(head as ArrayBuffer);
        if (bytes.length >= 12 && String.fromCharCode(...bytes.subarray(0, 8)) === 'OpusHead') preSkip = bytes[10] | (bytes[11] << 8);
      }
    },
    error: (e) => (failed = e),
  });
  encoder.configure({ codec: 'opus', sampleRate, numberOfChannels: 1, bitrate: 64_000 });
  // in pieces of a tenth of a second, as the encoder likes them
  const step = Math.round(sampleRate / 10);
  for (let at = 0; at < samples.length; at += step) {
    const piece = samples.slice(at, Math.min(samples.length, at + step));
    encoder.encode(new AudioData({
      format: 'f32-planar', sampleRate, numberOfChannels: 1, numberOfFrames: piece.length,
      timestamp: Math.round((at / sampleRate) * 1e6), data: piece,
    }));
  }
  await encoder.flush();
  encoder.close();
  if (failed) throw failed;
  const total = Math.round((samples.length * 48_000) / sampleRate);
  return pages(packets, preSkip, sampleRate, total);
}

function pages(packets: { data: Uint8Array; samples: number }[], preSkip: number, sampleRate: number, total: number): Uint8Array {
  const serial = (Math.random() * 0xffffffff) >>> 0;
  const out: Uint8Array[] = [];
  let sequence = 0;
  const page = (payloads: Uint8Array[], granule: number, flags: number) => out.push(oggPage(payloads, granule, serial, sequence++, flags));

  const head = new Uint8Array(19);
  head.set(ascii('OpusHead'));
  head[8] = 1; // version
  head[9] = 1; // channels
  head[10] = preSkip & 0xff;
  head[11] = preSkip >> 8;
  new DataView(head.buffer).setUint32(12, sampleRate, true);
  page([head], 0, 0x02);

  const vendor = ascii('Mizune');
  const tags = new Uint8Array(8 + 4 + vendor.length + 4);
  tags.set(ascii('OpusTags'));
  new DataView(tags.buffer).setUint32(8, vendor.length, true);
  tags.set(vendor, 12);
  page([tags], 0, 0);

  // a second of packets a page; the last page's position says where the line ends
  let granule = preSkip;
  for (let i = 0; i < packets.length; i += 50) {
    const group = packets.slice(i, i + 50);
    granule += group.reduce((sum, p) => sum + p.samples, 0);
    const last = i + 50 >= packets.length;
    page(group.map((p) => p.data), last ? preSkip + total : granule, last ? 0x04 : 0);
  }
  return concat(out);
}

function oggPage(payloads: Uint8Array[], granule: number, serial: number, sequence: number, flags: number): Uint8Array {
  const lacing: number[] = [];
  for (const p of payloads) {
    let left = p.length;
    while (left >= 255) {
      lacing.push(255);
      left -= 255;
    }
    lacing.push(left);
  }
  const body = concat(payloads);
  const bytes = new Uint8Array(27 + lacing.length + body.length);
  const view = new DataView(bytes.buffer);
  bytes.set(ascii('OggS'));
  bytes[5] = flags;
  view.setBigUint64(6, BigInt(granule), true);
  view.setUint32(14, serial, true);
  view.setUint32(18, sequence, true);
  bytes[26] = lacing.length;
  bytes.set(lacing, 27);
  bytes.set(body, 27 + lacing.length);
  view.setUint32(22, crc(bytes), true);
  return bytes;
}

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let i = 0; i < 256; i++) {
    let r = i << 24;
    for (let j = 0; j < 8; j++) r = r & 0x80000000 ? (r << 1) ^ 0x04c11db7 : r << 1;
    table[i] = r >>> 0;
  }
  return table;
})();

function crc(bytes: Uint8Array): number {
  let c = 0;
  for (const b of bytes) c = ((c << 8) ^ CRC_TABLE[((c >>> 24) ^ b) & 0xff]) >>> 0;
  return c;
}

const ascii = (text: string) => Uint8Array.from(text, (c) => c.charCodeAt(0));

function concat(parts: Uint8Array[]): Uint8Array {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of parts) {
    out.set(p, at);
    at += p.length;
  }
  return out;
}
