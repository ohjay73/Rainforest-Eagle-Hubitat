# Rainforest-Eagle-Hubitat 

This is for the connection of the hubitat and eagle 300 driver


 driver for the Rainforest Eagle that implements the uploader API

EagleTopShadow_25p-web-e1508790554722

Code

Based off the below driver code. 
hubitat/rainforest-eagle.driver.groovy at master · augoisms/hubitat · GitHub

Also available on Hubitat Package Manager.

Features

PowerMeter and EnergyMeter capabilities.
Implements the uploader API, so the Eagle pushes data to Hubitat (no polling).
Supported fragments: InstantaneousDemand, DeviceInfo, NetworkInfo, and CurrentSummationDelivered
Calculates energy based on summation reports.
Can automatically reset energy on a given day of the month.
If no updates are received within one minute, power is set to zero
Setup

Add a virtual device and select this driver.
Specify the Eagle's static IP address. Save.
Copy the hubUrl under State Variables.
Go to Settings > Cloud in the Eagle web UI.
Add a new cloud provider and paste in the hubUrl. Add Cloud.


Select your newly added provider and click Set Cloud.
In your 300 goto cloud and add new cloud provider ie Custom

Create a Destination and Label
Protocol is HTTP
Hostname is your Eagle 300 local IP
URL = /Rainforest
Port :39501
Format:XML RAW


No Eagle lockups! The Eagle does not like being polled for data and will lock up if you poll too frequently. The uploader API appears to be a better, more stable option.
TUsed for Eagle 300 only
Both your Hubitat and your Eagle need a static IP address.
