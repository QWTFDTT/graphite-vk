package com.wdtt.client
import org.junit.Assert.*
import org.junit.Test
class GraphiteControlRouteTest {
 @Test fun routesOnlyDeploymentControlPort(){GraphiteControlRoute.enabled=true;val d=GraphiteControlRoute.destination("195.82.146.67",56002)!!;assertEquals("31.76.39.127",d.address.hostAddress);assertEquals(56102,d.port);assertNull(GraphiteControlRoute.destination("195.82.146.67",56000));assertNull(GraphiteControlRoute.destination("other.example",56002))}
 @Test fun canDisableWithoutChangingVpnPeer(){try{GraphiteControlRoute.enabled=false;assertNull(GraphiteControlRoute.destination("195.82.146.67",56002))}finally{GraphiteControlRoute.enabled=true}}
 @Test fun createsUnconnectedSocket(){GraphiteControlRoute.socketFactory.createSocket().use{assertFalse(it.isConnected)}}
}
