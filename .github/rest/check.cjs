const fs = require('node:fs');
const path = require('node:path');
const {spawnSync} = require('node:child_process');
const YAML = require('yaml');

function discover(dir) {
  const files = [];
  if (!fs.existsSync(dir)) return files;
  for (const entry of fs.readdirSync(dir, {withFileTypes: true})) {
    const file = path.join(dir, entry.name);
    if (entry.isDirectory()) files.push(...discover(file));
    if (!entry.isFile() || !/\.(json|ya?ml)$/i.test(file)) continue;
    let doc;
    try {
      const text = fs.readFileSync(file, 'utf8');
      doc = /\.json$/i.test(file) ? JSON.parse(text) : YAML.parse(text);
    } catch (error) {
      throw new Error(file + ': ' + error.message);
    }
    if (/^(openapi|swagger)([.-]|$)/i.test(entry.name) ||
        doc?.openapi !== undefined || doc?.swagger !== undefined || doc?.paths !== undefined) {
      files.push(file);
    }
  }
  return files;
}

function lint(files, format = 'stylish') {
  const result = spawnSync('spectral', ['lint', '--ruleset', '.github/rest/rules.yaml',
    '--fail-severity', 'error', '--format', format, ...files], {encoding: 'utf8'});
  if (result.error) throw result.error;
  return result;
}

if (require.main === module) {
  const files = discover('contracts');
  if (!files.length) {
    console.log('검사할 OpenAPI 계약이 없습니다. 실제 API 검사를 건너뜁니다.');
  } else {
    const result = lint(files);
    process.stdout.write(result.stdout);
    process.stderr.write(result.stderr);
    process.exitCode = result.status ?? 1;
  }
}
module.exports = {discover, lint};
