import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './index.css'
import App from './App.tsx'
import { DemoProvider } from './demo/DemoProvider.tsx'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <DemoProvider><App /></DemoProvider>
  </StrictMode>,
)
