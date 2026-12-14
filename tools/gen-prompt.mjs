// Membuat system prompt OpenUI di build time (Kotlin tidak punya prompt()). PRD §26.8.
// Dijalankan di mesin developer/CI. Node hanya dipakai saat build; HP tidak memerlukannya.
//
// Pemakaian (dari folder tools/):
//   npm ci
//   ../gradlew -p .. :app:openuiExportSpec      # hasil: app/build/openui/openui-spec.json
//   node gen-prompt.mjs ../app/build/openui/openui-spec.json ../prompts ../app/src/main/assets/openui-system-prompt.txt
//
// Menulis DUA file:
//   <out>            prompt jawaban biasa (editMode=false): setiap jawaban adalah program utuh.
//   <out>-edit.txt   prompt edit dashboard (editMode=true): model mengirim tambalan statement saja.
// Alasan: editMode=true menyuruh model "Output ONLY statements that changed", yang salah untuk jawaban baru.
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { generateSystemPrompt } from "@openuidev/lang-core";

const [specPath, promptsDir, outPath] = process.argv.slice(2);
if (!specPath || !promptsDir || !outPath) {
  console.error("usage: node gen-prompt.mjs <openui-spec.json> <prompts-dir> <out.txt>");
  process.exit(2);
}

const spec = JSON.parse(readFileSync(specPath, "utf8"));
const soul = readFileSync(join(promptsDir, "soul.md"), "utf8").trim();
const rules = readFileSync(join(promptsDir, "rules.md"), "utf8")
  .split("\n").map((l) => l.trim())
  .filter((l) => l && !l.startsWith("#") && !l.startsWith("Satu aturan"));
// Contoh jawaban (Query + komponen). Dipisah dengan baris "---"; baris yang diawali "#" diabaikan.
const examples = (() => {
  try {
    return readFileSync(join(promptsDir, "examples.md"), "utf8")
      .split(/^---$/m)
      .map((b) => b.split("\n").filter((l) => !l.startsWith("#")).join("\n").trim())
      .filter(Boolean);
  } catch { return []; }
})();

if (!spec.tools || spec.tools.length === 0) {
  console.error("PERINGATAN: spec tidak punya tool. Jawaban tidak akan punya data live.");
}

// Kalimat bawaan lang-core yang melanggar aturan proyek. Masing-masing WAJIB ditemukan; bila lang-core
// berubah dan kalimatnya hilang, build gagal keras supaya tidak diam-diam memakai prompt yang salah.
const replacements = [
  {
    // Tanpa data karangan (PRD §26.3).
    bad: "use realistic mock data instead of fabricating a tool call.",
    good: "show a Notice saying the data is unavailable. Never invent data and never fabricate a tool call.",
  },
  {
    // Tidak ada tool loop: model tidak bisa memanggil tool sebelum menulis layar (PRD §26.2).
    bad: "1. FIRST: Call the most relevant tool to inspect the real data shape before generating code",
    good: "1. You cannot call tools yourself and you never see their results. The app runs every Query on the phone; read result fields exactly as the tool description names them",
  },
  {
    bad: "4. Use the real data from step 1 as condensed Query defaults (3-5 rows) so the UI renders immediately",
    good: "4. Query defaults are EMPTY shapes only (empty strings, empty arrays, status \"off\"). Never put example rows or numbers in defaults",
  },
];

function build(editMode) {
  let prompt = generateSystemPrompt({
    library: spec,
    promptOptions: {
      preamble: soul,
      additionalRules: rules,
      tools: spec.tools ?? [],
      inlineMode: false, // jawaban murni OpenUI Lang; OpenUIView menerima string apa adanya
      editMode,
      ...(examples.length ? { toolExamples: examples } : {}),
    },
  });
  if (spec.tools?.length) {
    for (const { bad, good } of replacements) {
      if (!prompt.includes(bad)) {
        console.error(`lang-core berubah: kalimat tidak ditemukan:\n  ${bad}\nPeriksa gen-prompt.mjs.`);
        process.exit(1);
      }
      prompt = prompt.replace(bad, good);
    }
  }
  if (/mock data/i.test(prompt)) {
    console.error("Prompt masih menyebut 'mock data'. Periksa gen-prompt.mjs.");
    process.exit(1);
  }
  return prompt;
}

const normal = build(false);
const edit = build(true);
const editPath = outPath.replace(/\.txt$/, "") + "-edit.txt";
mkdirSync(dirname(outPath), { recursive: true });
writeFileSync(outPath, normal);
writeFileSync(editPath, edit);
console.log(`OK ${outPath} (${normal.length} karakter, ${Object.keys(spec.components).length} komponen, ${(spec.tools ?? []).length} tool)`);
console.log(`OK ${editPath} (${edit.length} karakter, editMode)`);
