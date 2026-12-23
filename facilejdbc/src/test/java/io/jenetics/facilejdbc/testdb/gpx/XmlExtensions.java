/*
 * Facile JDBC Library (@__identifier__@).
 * Copyright (c) @__year__@ Franz Wilhelmstötter
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Author:
 *    Franz Wilhelmstötter (franz.wilhelmstoetter@gmail.com)
 */
package io.jenetics.facilejdbc.testdb.gpx;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.sql.SQLException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Document;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import io.jenetics.facilejdbc.UncheckedSQLException;

final class XmlExtensions {
	private XmlExtensions() {
	}

	static String encode(final Document document) {
		try {
			final var output = new StringWriter();
			TransformerFactory
				.newDefaultInstance()
				.newTransformer()
				.transform(new DOMSource(document), new StreamResult(output));

			return output.toString();
		} catch (TransformerException error) {
			throw new UncheckedSQLException(new SQLException("Cannot serialize GPX extensions", error));
		}
	}

	static Document decode(final String xml) throws SQLException {
		if (xml == null) {
			return null;
		}
		try {
			final var factory = DocumentBuilderFactory.newDefaultNSInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);

			return factory.newDocumentBuilder()
				.parse(new InputSource(new StringReader(xml)));
		} catch (ParserConfigurationException | SAXException | IOException error) {
			throw new SQLException("Cannot parse GPX extensions", error);
		}
	}

}
