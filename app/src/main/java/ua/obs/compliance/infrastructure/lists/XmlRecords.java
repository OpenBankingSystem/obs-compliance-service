package ua.obs.compliance.infrastructure.lists;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/** Reads a large XML file record by record. DTDs and external entities are off; the file must be well formed to its end. */
final class XmlRecords {
    record Node(String name, Map<String, String> attributes, List<Node> children, String text) {
        List<Node> all(String child) { return children.stream().filter(node -> node.name().equals(child)).toList(); }
        Node first(String child) { return children.stream().filter(node -> node.name().equals(child)).findFirst().orElse(null); }
        /** Empty when the element is missing. */
        String value(String child) { var node = first(child); return node == null ? "" : node.text(); }
        String attribute(String key) { return attributes.getOrDefault(key, "").strip(); }
    }
    private XmlRecords() { }

    static void read(InputStream input, java.util.Set<String> recordNames, Consumer<Node> consumer) throws IOException {
        var factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        try {
            var reader = factory.createXMLStreamReader(input);
            while (reader.hasNext()) if (reader.next() == XMLStreamConstants.START_ELEMENT && recordNames.contains(reader.getLocalName())) consumer.accept(node(reader, 0));
        } catch (XMLStreamException damaged) { throw new IOException("Malformed XML", damaged); }
    }
    private static Node node(XMLStreamReader reader, int depth) throws XMLStreamException {
        if (depth > 20) throw new XMLStreamException("Too deep");
        var name = reader.getLocalName();
        var attributes = new HashMap<String, String>();
        for (int i = 0; i < reader.getAttributeCount(); i++) attributes.put(reader.getAttributeLocalName(i), reader.getAttributeValue(i));
        var children = new ArrayList<Node>();
        var text = new StringBuilder();
        while (true) switch (reader.next()) {
            case XMLStreamConstants.START_ELEMENT -> children.add(node(reader, depth + 1));
            case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> text.append(reader.getText());
            case XMLStreamConstants.END_ELEMENT -> { return new Node(name, attributes, children, text.toString().strip()); }
            default -> { }
        }
    }
}
