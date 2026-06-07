/**
 * Rainforest Eagle Driver - Implements the uploader API
 *
 * Copyright (c) 2020 Justin Walker
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 *
 *
 * v1.0.0 - Initial version (2020-04-26)
 * v1.0.1 - Added health check (2020-12-12)
 * v1.0.2 - Fix for parsing Eagle 200 summation (2020-12-18)
 * v1.0.3 - Added support for price & cost (2021-01-05)
 * v1.0.4 - Added null check in hex conversion (2021-01-09)
 * v1.0.5 - NetworkInfo parsing improvements, added status attribute (2021-01-11)
 * v1.1.0 - Add support to reset energy daily, add secondary cloud provider (ahndee, 2021-03-14)
 * v1.1.1 - Rename preference to logEnable to align with native drivers (2023-04-08)
 * v1.1.7 - Flattened ternary expressions to clean if/else blocks to fix web IDE compiler bugs (2026-06-06)
 *
 */

import groovy.transform.Field

metadata {
    definition(name: 'Rainforest Eagle', namespace: 'augoisms', author: 'Justin Walker') {
        capability 'PowerMeter'
        capability 'EnergyMeter'
        capability 'Sensor'

        command 'resetEnergy'

        attribute 'cost', 'number'
        attribute 'costPerHour', 'number'
        attribute 'price', 'number'
        attribute 'status', 'string'
    }
}

preferences {
    input name: 'eagleIP', type: 'string', title:'<b>Eagle IP Address</b>', description: '<div><i>Please use a static IP.</i></div><br>', required: true
    input name: 'reportWatts', type: 'bool', title:'<b>Report Power in Watts?</b>', description: '<div><i>Default reporting is in kW. Energy is always in kWh.</i></div><br>', defaultValue: true
    input name: 'autoResetEnergy', type: 'enum', title: '<b>Automatically Reset Energy</b>', description: '<div><i>Reset energy on the specified day every month.</i></div></br>', options: daysOptions, defaultValue: 'Disabled'
    input name: 'logEnable', type: 'bool', title: '<b>Enable Logging?</b>', description: '<div><i>Automatically disables after 30 minutes.</i></div><br>', defaultValue: false
    input name: 'secondaryUploadEnabled', type: 'bool', title: '<b>Enable Secondary Uploader?</b>', description: '<div><i>Forward reports to secondary cloud provider.</i></div><br>', defaultValue: false
    input name: 'secondaryUploadURL', type: 'string', title: '<b>Secondary Uploader URI</b>', description: '<div><i>Full URI to forward energy reports to.</i></div><br>'
}

def installed() {
    installedUpdated()
}

def updated() {
    installedUpdated()
}

void installedUpdated() {
    unschedule()

    state.remove('connectionStatus')

    setNetworkAddress()

    if (settings.logEnable) runIn(1800, disableLogging)

    if (autoResetEnergy && autoResetEnergy != 'Disabled') {
        if (autoResetEnergy == 'Daily') {
            schedule("0 0 0 ? * * *", 'resetEnergy')
        } else {
            schedule("0 0 0 ${autoResetEnergy} * ? *", 'resetEnergy')
        }
    }

    if (settings.secondaryUploadEnabled && settings.secondaryUploadURL == '') {
        settings.secondaryUploadEnabled = false
    }
    runEvery1Minute('healthCheck')
}

def parse(String description) {
    def msg = parseLanMessage(description)
    
    if (!msg.body) {
        return
    }

    def body
    boolean isJson = false

    try {
        body = parseJson(msg.body)
        isJson = true
    } catch (Exception e) {
        try {
            body = new XmlSlurper().parseText(new String(msg.body))
        } catch (Exception xmlEx) {
            return
        }
    }

    if (isJson) {
        if (body?.metering?.instantaneous_demand) {
            def demandData = body.metering.instantaneous_demand
            int demand = demandData.demand != null ? demandData.demand.toInteger() : 0
            int multiplier = demandData.multiplier != null ? demandData.multiplier.toInteger() : 1
            int divisor = demandData.divisor != null ? demandData.divisor.toInteger() : 1

            def value = (demand * multiplier) / divisor
            
            def reportedValue = value
            def unit = 'kW'
            
            if (reportWatts) {
                reportedValue = Math.round(value * 1000)
                unit = 'W'
            }

            sendEvent(name: 'power', value: reportedValue, unit: unit)

            def currentPrice = 0
            if (device.currentValue('price') != null) {
                currentPrice = device.currentValue('price')
            }
            def costPerHour = round2(value * currentPrice)
            sendEvent(name: 'costPerHour', value: costPerHour)
        }
        
        if (body?.metering?.current_summation_delivered) {
            def summationData = body.metering.current_summation_delivered
            
            double deliveredValue = 0
            if (summationData.summation_delivered != null) {
                deliveredValue = summationData.summation_delivered.toDouble()
            }
            
            double receivedValue = 0
            if (summationData.summation_received != null) {
                receivedValue = summationData.summation_received.toDouble()
            }
            
            state.summationDelivered = deliveredValue
            state.summationReceived = receivedValue

            if (state.energyStart) {
                def totalEnergy = deliveredValue - receivedValue - state.energyStart
                sendEvent(name: 'energy', value: totalEnergy, unit: 'kWh')
                
                def currentPrice = 0
                if (device.currentValue('price') != null) {
                    currentPrice = device.currentValue('price')
                }
                def costEnergy = round2(totalEnergy * currentPrice)
                sendEvent(name: 'cost', value: costEnergy)
            } else {
                state.energyStart = deliveredValue - receivedValue
                sendEvent(name: 'energy', value: 0, unit: 'kWh')
                sendEvent(name: 'cost', value: 0)
            }
        }
    } 
    else {
        if (body?.InstantaneousDemand?.Demand?.text()) {
            parseInstantaneousDemand(body.InstantaneousDemand)
        }

        if (body?.DeviceInfo?.DeviceMacId?.text()) {
            parseDeviceInfo(body.DeviceInfo)
        }

        if (body?.NetworkInfo?.DeviceMacId?.text()) {
            parseNetworkInfo(body.NetworkInfo)
        }

        if (body?.ConnectionStatus?.DeviceMacId?.text()) {
            parseNetworkInfo(body.ConnectionStatus)
        }

        if (body?.CurrentSummationDelivered?.SummationDelivered?.text()) {
            parseCurrentSummation(body.CurrentSummationDelivered)
        }

        if (body?.CurrentSummation?.SummationDelivered?.text()) {
            parseCurrentSummation(body.CurrentSummation)
        }

        if (body?.PriceCluster?.Price?.text()) {
            parsePriceCluster(body.PriceCluster)
        }
    }

    if (settings.secondaryUploadEnabled) {
       def postParams = [
                uri: settings.secondaryUploadURL,
                body: msg.body,
                headers: ["Content-Type": isJson ? "application/json" : "application/xml"]
            ]
        try {
            httpPost(postParams) {}
        }
        catch (Exception e) {
            // handle error smoothly
        }
    }

    state.lastReport = now()
}

void resetEnergy() {
    state.remove('energyStart')
    state.remove('energyStartTimestamp')
    sendEvent(name: 'energy', value: 0, unit: 'kWh')
}

void setNetworkAddress() {
    if (!settings.eagleIP) {
        state.hubUrl = "http://${location.hub.localIP}:39501"
        return
    }

    def dni = convertIPtoHex(settings.eagleIP)
    if (device.deviceNetworkId != "$dni") {
        device.deviceNetworkId = "$dni"
    }

    state.hubUrl = "http://${location.hub.localIP}:39501"
}

void parseInstantaneousDemand(InstantaneousDemand) {
    int demand = convertHexToInt(InstantaneousDemand.Demand.text())
    int multiplier = convertHexToInt(InstantaneousDemand.Multiplier.text())
    if (multiplier == 0) { multiplier = 1 }

    int divisor = convertHexToInt(InstantaneousDemand.Divisor.text())
    if (divisor == 0) { divisor = 1 }

    def value = (demand * multiplier) / divisor
    
    def reportedValue = value
    def unit = 'kW'
    
    if (reportWatts) {
        reportedValue = Math.round(value * 1000)
        unit = 'W'
    }

    sendEvent(name: 'power', value: reportedValue, unit: unit)

    def currentPrice = 0
    if (device.currentValue('price') != null) {
        currentPrice = device.currentValue('price')
    }
    def costPerHour = round2(value * currentPrice)
    sendEvent(name: 'costPerHour', value: costPerHour)
}

void parseDeviceInfo(deviceInfo) {
    updateDeviceData('zigbeeMacId', deviceInfo.DeviceMacId.text())
    updateDeviceData('installCode', deviceInfo.InstallCode.text())
    updateDeviceData('linkKey', deviceInfo.LinkKey.text())
    updateDeviceData('fwVersion', deviceInfo.FWVersion.text())
    updateDeviceData('hwVersion', deviceInfo.HWVersion.text())
    updateDeviceData('imageType', deviceInfo.ImageType.text())
    updateDeviceData('modelId', deviceInfo.ModelId.text())
    updateDeviceData('dateCode', deviceInfo.DateCode.text())
}

void parseNetworkInfo(networkInfo) {
    if (getDataValue('zigbeeMacId') != networkInfo.DeviceMacId.text()) return

    updateDeviceData('meterMacId', networkInfo.CoordMacId.text() ?: networkInfo.MeterMacId.text())

    sendEvent(name: 'status', value: networkInfo.Status.text())
    state.channel = networkInfo.Channel.text()
    state.connectionStrength = convertHexToInt(networkInfo.LinkStrength.text()) + "%"
}

void parseCurrentSummation(summation) {
    int delivered = convertHexToInt(summation.SummationDelivered.text())
    int received = convertHexToInt(summation.SummationReceived.text())

    int timestamp = convertHexToInt(summation.TimeStamp.text())
    def dateString = utc2000ToDate(timestamp)

    int multiplier = convertHexToInt(summation.Multiplier.text())
    if (multiplier == 0) { multiplier = 1 }

    int divisor = convertHexToInt(summation.Divisor.text())
    if (divisor == 0) { divisor = 1 }

    def deliveredValue = (delivered * multiplier) / divisor
    def receivedValue = (received * multiplier) / divisor

    state.summationDelivered = deliveredValue
    state.summationReceived = receivedValue
    state.summationTimestamp = dateString

    if (state.energyStart) {
        def totalEnergy = deliveredValue - receivedValue - state.energyStart
        sendEvent(name: 'energy', value: totalEnergy, unit: 'kWh')

        def currentPrice = 0
        if (device.currentValue('price') != null) {
            currentPrice = device.currentValue('price')
        }
        def costEnergy = round2(totalEnergy * currentPrice)
        sendEvent(name: 'cost', value: costEnergy)
    }
    else {
        state.energyStart = deliveredValue - receivedValue
        state.energyStartTimestamp = dateString
        sendEvent(name: 'energy', value: 0, unit: 'kWh')
        sendEvent(name: 'cost', value: 0)
    }
}

void parsePriceCluster(priceCluster) {
    int price = convertHexToInt(priceCluster.Price.text())
    int trailingDigits = convertHexToInt(priceCluster.TrailingDigits.text())

    def priceKwh = 0
    if (price > 0) {
        priceKwh = Double.parseDouble("${price}e-${trailingDigits}")
    }
    sendEvent(name: 'price', value: priceKwh)
}

void updateDeviceData(String key, String value) {
    if (device.data[key] != value) {
        updateDataValue(key, value)
    }
}

void healthCheck() {
    if (state.lastReport != null) {
        if(state.lastReport >= now() - (1 * 60 * 1000)) {
            // connection healthy
        }
        else {
            def unit = 'kW'
            if (reportWatts) { unit = 'W' }
            sendEvent(name: 'power', value: '0', unit: unit)
            sendEvent(name: 'status', value: 'Disconnected')
        }
    }
}

private Integer convertHexToInt(hex) {
    return hex ? new BigInteger(hex[2..-1], 16) : 0
}

private String convertIPtoHex(ipAddress) {
    String hex = ipAddress.tokenize( '.' ).collect {  String.format( '%02x', it.toInteger() ) }.join()
    return hex.toUpperCase()
}

private String utc2000ToDate(int seconds) {
    int unix200Time = 946684800
    int unixSeconds = seconds + unix200Time
    long unixMilliseconds = unixSeconds * 1000L
    new Date(unixMilliseconds).format('yyyy-MM-dd h:mm', location.timeZone)
}

void disableLogging() {
    device.updateSetting('logEnable',[value:'false',type:'bool'])
}

void logDebug(str) {
    // legacy hook signature
}

@Field static List daysOptions = ['Disabled','Daily','1','2','3','4','5','6','7','8','9','10','11','12','13','14','15','16','17','18','19','20','21','22','23','24','25','26','27','28','29','30','31']

BigDecimal round2(BigDecimal value) {
    return Math.round(value * 100) / 100
}
