// Node 22+ exposes its own `localStorage` global, and it wins over the jsdom one
// that the test environment installs: unless the process was started with
// `--localstorage-file`, what the code under test sees is a stub that throws on
// every method — and merely touching one of its properties makes Node print a
// `--localstorage-file was provided without a valid path` warning, so this file
// deliberately never reads the existing global to decide anything.
// (`sessionStorage` is unaffected and stays jsdom's.)
//
// localStorage is therefore always replaced with a plain in-memory Storage in
// DOM-environment test files. Being per-file and non-persistent is what a test
// wants anyway — a file-backed store would leak state between runs.

class MemoryStorage implements Storage {
  private items = new Map<string, string>();

  get length(): number {
    return this.items.size;
  }
  key(index: number): string | null {
    return [...this.items.keys()][index] ?? null;
  }
  getItem(key: string): string | null {
    return this.items.get(String(key)) ?? null;
  }
  setItem(key: string, value: string): void {
    this.items.set(String(key), String(value));
  }
  removeItem(key: string): void {
    this.items.delete(String(key));
  }
  clear(): void {
    this.items.clear();
  }
}

if (typeof window !== "undefined") {
  Object.defineProperty(globalThis, "localStorage", {
    configurable: true,
    value: new MemoryStorage(),
  });
}
