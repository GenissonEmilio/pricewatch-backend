const assert = require("node:assert/strict");
const { readFile } = require("node:fs/promises");
const { join } = require("node:path");
const { before, test } = require("node:test");
const SwaggerParser = require("@apidevtools/swagger-parser");
const Ajv2020 = require("ajv/dist/2020");
const addFormats = require("ajv-formats");
const YAML = require("yaml");

const contractPath = join(__dirname, "../../docs/openapi.yaml");
const ajv = new Ajv2020({ allErrors: true, strictTypes: false });
addFormats(ajv);
ajv.addFormat("password", true);

let contract;

before(async () => {
  const source = await readFile(contractPath, "utf8");
  contract = await SwaggerParser.validate(YAML.parse(source), {
    resolve: { external: false },
  });
});

function validateExample(exampleHolder, label) {
  const examples = Object.hasOwn(exampleHolder, "example")
    ? [{ value: exampleHolder.example }]
    : Object.values(exampleHolder.examples ?? {});
  assert.ok(examples.length > 0, `${label}: exemplo obrigatório`);

  const validate = ajv.compile(exampleHolder.schema);
  for (const { value } of examples) {
    assert.ok(
      validate(value),
      `${label}: ${ajv.errorsText(validate.errors)}`,
    );
  }
}

test("todos os parâmetros, corpos e respostas JSON têm exemplos válidos", () => {
  for (const [route, pathItem] of Object.entries(contract.paths)) {
    for (const parameter of pathItem.parameters ?? []) {
      validateExample(parameter, `${route} parâmetro ${parameter.name}`);
    }
    for (const [method, operation] of Object.entries(pathItem)) {
      if (!operation.operationId) continue;

      const label = `${method.toUpperCase()} ${route}`;
      assert.ok(
        ["implemented", "planned"].includes(operation["x-implementation"]),
        `${label}: estágio ausente`,
      );
      for (const parameter of operation.parameters ?? []) {
        validateExample(parameter, `${label} parâmetro ${parameter.name}`);
      }
      for (const request of Object.values(operation.requestBody?.content ?? {})) {
        validateExample(request, `${label} requisição`);
      }
      for (const [status, response] of Object.entries(operation.responses)) {
        if (status === "204") {
          assert.equal(response.content, undefined, `${label} 204 sem corpo`);
        } else {
          validateExample(response.content["application/json"], `${label} ${status}`);
        }
        for (const [name, header] of Object.entries(response.headers ?? {})) {
          validateExample(header, `${label} ${status} cabeçalho ${name}`);
        }
      }
    }
  }
});

test("cadastro rejeita papel enviado pelo cliente e senha fora do limite", () => {
  const request = contract.paths["/auth/register"].post.requestBody.content["application/json"];
  const validate = ajv.compile(request.schema);

  assert.equal(validate({ ...request.example, role: "admin" }), false);
  assert.equal(validate({ ...request.example, password: "curta" }), false);
});

test("alertas rejeitam alvo inválido, PATCH vazio e troca de variante", () => {
  const create = contract.paths["/alerts"].post.requestBody.content["application/json"];
  const update = contract.paths["/alerts/{id}"].patch.requestBody.content["application/json"];
  const validateCreate = ajv.compile(create.schema);
  const validateUpdate = ajv.compile(update.schema);

  assert.equal(validateCreate({ ...create.example, targetPriceCents: 0 }), false);
  assert.equal(validateCreate({ ...create.example, targetPriceCents: 120.5 }), false);
  assert.equal(validateUpdate({}), false);
  assert.equal(validateUpdate({ productId: create.example.productId }), false);
});

test("ofertas distinguem frete desconhecido, preço ausente e cotação explícita", () => {
  const schema = contract.components.schemas.Observation;
  const validate = ajv.compile(schema);
  const observation = contract.components.examples.SnapshotInput.value.observation;

  assert.equal(validate(observation), true);
  assert.equal(validate({ ...observation, currency: null }), false);
  assert.equal(validate({ ...observation, priceCents: null, currency: null }), true);
  assert.equal(validate({ ...observation, shipping: { status: "unknown", amountCents: 0 } }), false);
  assert.equal(validate({ ...observation, shipping: { status: "quoted", amountCents: 0 } }), false);
});

test("captura administrativa exige papel, chave e código de conflito específico", () => {
  const operation = contract.paths["/admin/offers/{id}/price-snapshots"].post;
  const key = operation.parameters.find(({ name }) => name === "Idempotency-Key");
  const validateKey = ajv.compile(key.schema);
  const conflict = operation.responses["409"].content["application/json"];
  const validateConflict = ajv.compile(conflict.schema);

  assert.deepEqual(operation.security, [{ bearerAuth: [] }]);
  assert.equal(operation["x-required-role"], "admin");
  assert.equal(key.required, true);
  assert.equal(validateKey(""), false);
  assert.equal(validateConflict(conflict.example), true);
  assert.equal(validateConflict({ error: { ...conflict.example.error, code: "NOT_FOUND" } }), false);
});
