package it.grational.proxy

class NoProxy implements ExclusionList {
	private final List<InetSocketAddress> list

	NoProxy() {
		this.list = parseEnv()
	}

	private List<InetSocketAddress> parseEnv() {
		System.getenv().get('no_proxy')
		?.tokenize(',')
		?.collect { elem ->
			def splitted = elem.trim().replaceFirst(/^\./,'').tokenize(':')
			String host = splitted.first()
			Integer port = ( splitted.size() == 1 ) ? Default.ANY.port : (splitted.last() as Integer)
			return InetSocketAddress.createUnresolved(host, port)
		} ?: []
	}

	@Override
	Boolean exclude(URL url) {
		String host = url.host.toLowerCase(Locale.ROOT)
		Integer port = (url.port != -1) ? url.port : defaultPortBy(url.protocol)
		return list.any { addr ->
			String suffix = addr.hostString.toLowerCase(Locale.ROOT)
			(addr.port == Default.ANY.port || addr.port == port) &&
				(host == suffix || host.endsWith('.' + suffix))
		}
	}

	private Integer defaultPortBy(String protocol) {
		Integer result = Default.HTTP.port
		if ( protocol )
			result = (protocol.toUpperCase() as Default).getPort()
		return result
	}

	private enum Default {
		ANY   { @Override Integer getPort() { 0 } },
		HTTP  { @Override Integer getPort() { 80 } },
		HTTPS { @Override Integer getPort() { 443 } },
		FTP   { @Override Integer getPort() { 21 } }
		abstract Integer getPort()
	}

}
