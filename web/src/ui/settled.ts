import { useEffect, useState } from 'react'

export function useSettled<Value>(value: Value, wait = 400) {
  const [settled, setSettled] = useState(value)
  useEffect(() => {
    const timer = setTimeout(() => {
      setSettled(value)
    }, wait)
    return () => {
      clearTimeout(timer)
    }
  }, [value, wait])
  return settled
}
