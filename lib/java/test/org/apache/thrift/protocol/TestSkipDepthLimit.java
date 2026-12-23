/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.thrift.protocol;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;

import org.apache.thrift.TConfiguration;
import org.apache.thrift.transport.TMemoryInputTransport;

import junit.framework.TestCase;

/**
 * Tests that TProtocol.skip() and TProtocolUtil.skip() follow at most the recursion limit of the
 * transport configuration (64 by default) when skipping nested data.
 * Ported from upstream 735a976a and deeebfac; JUnit 3 style to match this tree.
 */
public class TestSkipDepthLimit extends TestCase {

  @Override
  protected void tearDown() throws Exception {
    // setMaxSkipDepth() is a JVM-wide setting; put it back to "not set" for the other tests
    Field field = TProtocolUtil.class.getDeclaredField("maxSkipDepth");
    field.setAccessible(true);
    field.set(null, null);
    super.tearDown();
  }

  /**
   * TBinaryProtocol bytes of a struct holding {@code depth} nested structs, each in field 1.
   * Skipping it as a STRUCT goes {@code depth + 1} levels deep.
   */
  private static byte[] nestedStructs(int depth) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (int i = 0; i < depth; i++) {
      out.write(TType.STRUCT); // field type
      out.write(0x00); // field id, high byte
      out.write(0x01); // field id, low byte
    }
    for (int i = 0; i <= depth; i++) {
      out.write(TType.STOP); // end of each struct, innermost first
    }
    return out.toByteArray();
  }

  private static TBinaryProtocol protocol(byte[] data) throws Exception {
    return new TBinaryProtocol(new TMemoryInputTransport(data));
  }

  private static TBinaryProtocol protocol(byte[] data, int recursionLimit) throws Exception {
    TConfiguration config = TConfiguration.custom().setRecursionLimit(recursionLimit).build();
    return new TBinaryProtocol(new TMemoryInputTransport(config, data));
  }

  private static void assertDepthLimit(TProtocolException e) {
    assertEquals("expected DEPTH_LIMIT", TProtocolException.DEPTH_LIMIT, e.getType());
  }

  public void testNoLimitByDefault() throws Exception {
    // unset, skip() follows any depth, as it did before the setting existed
    TBinaryProtocol proto = protocol(nestedStructs(200));
    TProtocolUtil.skip(proto, TType.STRUCT);
    assertEquals(0, proto.getTransport().getBytesRemainingInBuffer());
    proto = protocol(nestedStructs(200));
    proto.skip(TType.STRUCT);
    assertEquals(0, proto.getTransport().getBytesRemainingInBuffer());
    assertEquals(Integer.MAX_VALUE, TProtocolUtil.skipDepth(protocol(new byte[0]), null, null));
    assertEquals(Integer.MAX_VALUE, TProtocolUtil.skipDepth(protocol(new byte[0]), null, " "));
  }

  public void testANumberSetsTheDepth() throws Exception {
    int depth = TProtocolUtil.skipDepth(protocol(new byte[0]), null, "64");
    assertEquals(64, depth);
    try {
      TProtocolUtil.skip(protocol(nestedStructs(64)), TType.STRUCT, depth);
      fail("skip() must stop at the set depth");
    } catch (TProtocolException e) {
      assertDepthLimit(e);
    }
    TBinaryProtocol proto = protocol(nestedStructs(63));
    TProtocolUtil.skip(proto, TType.STRUCT, depth);
    assertEquals(0, proto.getTransport().getBytesRemainingInBuffer());
    try {
      protocol(nestedStructs(64)).skip(TType.STRUCT, depth);
      fail("TProtocol.skip() must stop at the set depth");
    } catch (TProtocolException e) {
      assertDepthLimit(e);
    }
  }

  public void testTransportFollowsTheConfiguredRecursionLimit() throws Exception {
    final int limit = 5;
    TBinaryProtocol proto = protocol(nestedStructs(limit), limit);
    assertEquals(limit, TProtocolUtil.skipDepth(proto, null, "transport"));
    assertEquals(TConfiguration.DEFAULT_RECURSION_DEPTH,
        TProtocolUtil.skipDepth(protocol(new byte[0]), null, "transport"));
    try {
      TProtocolUtil.skip(proto, TType.STRUCT, TProtocolUtil.skipDepth(proto, null, "transport"));
      fail("skip() must stop at the transport's recursion limit");
    } catch (TProtocolException e) {
      assertDepthLimit(e);
    }
  }

  public void testAnUnusableSettingMeansNoLimit() throws Exception {
    assertEquals(Integer.MAX_VALUE, TProtocolUtil.skipDepth(protocol(new byte[0]), null, "deep"));
    assertEquals(Integer.MAX_VALUE, TProtocolUtil.skipDepth(protocol(new byte[0]), null, "0"));
  }

  public void testSetMaxSkipDepthTakesPrecedence() throws Exception {
    assertEquals(3, TProtocolUtil.skipDepth(protocol(new byte[0]), 3, "64"));
    TProtocolUtil.setMaxSkipDepth(3);
    try {
      TProtocolUtil.skip(protocol(nestedStructs(3)), TType.STRUCT);
      fail("an explicit setMaxSkipDepth() value must be used by TProtocolUtil.skip()");
    } catch (TProtocolException e) {
      assertDepthLimit(e);
    }
    TProtocolUtil.skip(protocol(nestedStructs(2)), TType.STRUCT);
  }
}
