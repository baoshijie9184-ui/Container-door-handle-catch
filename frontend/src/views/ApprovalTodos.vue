<template>
  <div class="approval-todos-page">
    <CollaborationTodos />
  </div>
</template>

<script setup>
import CollaborationTodos from '../components/CollaborationTodos.vue'
</script>

<style scoped>
.approval-todos-page {
  display: grid;
  gap: 16px;
}

.approval-todos-page :deep(.collaboration-todos) {
  margin: 0;
}
</style>
