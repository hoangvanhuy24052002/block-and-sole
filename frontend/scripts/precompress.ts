import { readdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { promisify } from 'node:util';
import { brotliCompress, constants } from 'node:zlib';

const compress = promisify(brotliCompress);

/**
 * Writes a `.br` next to every script and style in the folder (Phase 17b). nginx sends it to browsers that accept
 * Brotli. Every file gets one, even tiny ones: nginx does not check whether it exists. Returns how many.
 */
export async function precompress(folder: string): Promise<number> {
  const names = (await readdir(folder)).filter((name) => /\.(js|css)$/.test(name));
  await Promise.all(names.map(async (name) => {
    const file = join(folder, name);
    const plain = await readFile(file);
    await writeFile(`${file}.br`, await compress(plain, {
      params: { [constants.BROTLI_PARAM_QUALITY]: 11, [constants.BROTLI_PARAM_SIZE_HINT]: plain.length },
    }));
  }));
  return names.length;
}

const folder = process.argv[2];
if (folder && process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const count = await precompress(folder);
  if (count === 0) throw new Error(`No scripts or styles in ${folder}`);
  console.warn(`Compressed ${count} files`);
}
