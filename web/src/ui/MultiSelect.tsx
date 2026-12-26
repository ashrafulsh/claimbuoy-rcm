import { Select, type SelectProps } from 'antd'

export function MultiSelect<Value>({ mode = 'multiple', ...props }: Omit<SelectProps<Value[]>, 'mode'> & { mode?: 'multiple' | 'tags' }) {
  return (
    <div
      className="cb-multi"
      onKeyDownCapture={(event) => {
        if (event.key === 'Tab') event.stopPropagation()
      }}
    >
      <Select<Value[]> mode={mode} {...props} />
    </div>
  )
}
