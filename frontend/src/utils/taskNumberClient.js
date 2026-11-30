import {accountSession} from './accountContext'
import {accountFetch} from './accountFetch'
import {createTaskNumberLookup,normalizedTaskNumber} from './taskNumbers'
export {normalizedTaskNumber}
export const taskNumbers=createTaskNumberLookup({session:accountSession,fetcher:accountFetch})
