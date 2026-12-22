import antfu from '@antfu/eslint-config'

export default antfu(
  {
    vue: true,
    typescript: true,
    // ESLint 聚焦正确性与架构红线，不因括号换行、JSON 键排序等纯格式偏好打断开发。
    stylistic: false,
    jsonc: false,
    yaml: false,
    markdown: false,
    // 增量卡口：当前忽略历史老页面、临时预览壳与生成产物，
    // 严格检查新业务目录（src/features/**、src/utils/**）及核心底座文件。
    ignores: [
      'dist/**',
      'node_modules/**',
      'public/**',
      'preview-mock/**',
      'src/preview/**',
      'src/generated/**',
      'src/App.vue',
      'src/env.d.ts',
      'src/pages/**',
      'src/components/**',
      'src/composables/**',
      'src/config/**',
      'src/directives/**',
      'src/styles/**',
    ],
  },
  {
    rules: {
      // 核心防错红线（与 AGENTS.md 保持一致）
      'ts/no-explicit-any': 'error',
      'vue/no-v-html': 'error',
      'vue/block-order': ['error', { order: ['template', 'script', 'style'] }],

      // 放开无害的个人风格差异，避免误杀合法写法
      'perfectionist/sort-imports': 'off',
      'perfectionist/sort-named-imports': 'off',
      'import/consistent-type-specifier-style': 'off',
      'ts/consistent-type-definitions': 'off',
      'jsdoc/check-param-names': 'off',
      'vue/custom-event-name-casing': 'off',
      'vue/define-macros-order': 'off',
      'vue/attributes-order': 'off',
      'vue/html-self-closing': 'off',
      'vue/singleline-html-element-content-newline': 'off',
    },
  },
)
