import { ref } from 'vue'
import { fetchCollectionCities } from '../api/resourceOptions'

export function useCollectionCities() {
  const cities = ref([])
  const loading = ref(false)
  const error = ref(false)

  async function load() {
    if (loading.value || cities.value.length) return
    loading.value = true
    error.value = false
    try {
      const { data } = await fetchCollectionCities()
      if (data?.code !== 200 || !Array.isArray(data.data) || !data.data.length) throw new Error()
      cities.value = data.data
    } catch {
      error.value = true
    } finally {
      loading.value = false
    }
  }

  return { cities, loading, error, load }
}
