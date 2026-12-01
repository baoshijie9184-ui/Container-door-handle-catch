import request from './request'

export const fetchEmployeesForSelect = () => request.get('/api/employees', { params: { size: 200 } })

export const fetchDevicesForSelect = () => request.get('/api/devices', { params: { size: 200 } })

export const fetchCollectionCities = () => request.get('/api/dashboard/collection-cities')

export const fetchCollectionHandoffs = () => request.get('/api/operations/field-dispatch/handoffs')
