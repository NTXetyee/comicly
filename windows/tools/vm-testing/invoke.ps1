param([string]$Id)
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$p = Get-Process Comicly | Select-Object -First 1
$root = [System.Windows.Automation.AutomationElement]::FromHandle($p.MainWindowHandle)
$c = New-Object System.Windows.Automation.PropertyCondition([System.Windows.Automation.AutomationElement]::AutomationIdProperty, $Id)
$e = $root.FindFirst([System.Windows.Automation.TreeScope]::Descendants, $c)
if (-not $e) { "not found"; exit }
"found: " + $e.Current.Name + " enabled=" + $e.Current.IsEnabled + " offscreen=" + $e.Current.IsOffscreen + " rect=" + $e.Current.BoundingRectangle
$e.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke()
