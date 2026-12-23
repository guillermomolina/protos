- PERF086: A prelude name read inside an object body, as in `{ items: Array }`,
  is read through cached property nodes instead of the general lookup. Lookup
  order and Errors are unchanged.
