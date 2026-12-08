<template>
  <section class="page-shell approval-todos-page">
    <PageHero title="审批待办" icon="DocumentChecked" />
    <CollaborationTodos :show-title="false" paginated />
  </section>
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
