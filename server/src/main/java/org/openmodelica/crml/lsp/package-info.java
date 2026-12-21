/**
 * The CRML language server: the protocol side. {@link org.openmodelica.crml.lsp.CrmlLanguageServer}
 * declares the capabilities and {@link org.openmodelica.crml.lsp.CrmlTextDocumentService}
 * answers the requests, with the package groups of
 * {@link org.openmodelica.crml.lsp.analysis} and the editor features of the
 * {@code features} subpackages.
 *
 * <p>Dependencies go one way: this package uses {@code analysis} and the
 * features; {@code analysis} uses the features; a feature uses only
 * {@code document}, {@code scope} and {@code packages}, never another
 * feature but for {@code translation}, which places its problems as
 * {@code diagnostics} does.
 */
package org.openmodelica.crml.lsp;
