<template>
  <el-select v-model="value" v-bind="$attrs" aria-label="采集城市" filterable allow-create default-first-option clearable value-on-clear=""
    :loading="loading" :disabled="disabled || (!cities.length && loading)">
    <el-option v-for="city in cities" :key="city" :label="city" :value="city" />
  </el-select>
  <el-button v-if="error" link type="primary" @click="load">重新读取城市列表</el-button>
</template>

<script setup>
import { onMounted } from 'vue'
import { useCollectionCities } from '../composables/useCollectionCities'

defineOptions({ inheritAttrs: false })
defineProps({ disabled: Boolean })
const value = defineModel({ type: String })
const { cities, loading, error, load } = useCollectionCities()
onMounted(load)
</script>
